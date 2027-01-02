package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;

import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.RawHttp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/** The eventing half of the link end to end: a SUBSCRIBE to a fake speaker, then a NOTIFY back over a raw socket. */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class EventingTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final String PATH = GenaClient.path(EventService.AV_TRANSPORT);

    private LinkRig rig;
    private ManualScheduler scheduler;
    private final SpeakerAddresses addresses = new SpeakerAddresses();
    private final List<LinkKey> reads = new CopyOnWriteArrayList<>();
    /** The link's executor: the listener has threads of its own, so nothing may run under a submitter's locks. */
    private final LossRig.Gate gate = new LossRig.Gate(false);
    private Eventing eventing;
    private LinkKey key;

    @BeforeEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void start() {
        rig = new LinkRig(1);
        scheduler = new ManualScheduler(rig.clock);
        key = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
        rig.speaker(1).always(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
    }

    @AfterEach
    @Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void stop() {
        gate.open();
        if (eventing != null) {
            eventing.stopListener();
            eventing.close();
        }
        rig.close();
    }

    private void eventing(Optional<InetAddress> advertise, InetSocketAddress bind, LocalAddress.Route route) {
        LinkSettings settings = new LinkSettings("", advertise, route, bind, List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        eventing = new Eventing(settings, rig.clocks, scheduler, gate, addresses, rig.health, rig.cache,
            rig.hub, reads::add, rig.applied, rig.told, rig.sources);
    }

    private void listening() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        eventing(Optional.of(loopback), new InetSocketAddress(loopback, 0), target -> Optional.empty());
        eventing.start();
    }

    private String notify(String sid, long seq, String body) {
        String host = InetAddress.getLoopbackAddress().getHostAddress() + ":" + eventing.port();
        String token = tokenOfSubscribe();
        return RawHttp.request("NOTIFY", "/notify/" + token, "Host: " + host, "NT: upnp:event",
            "NTS: upnp:propchange", "SID: " + sid, "SEQ: " + seq, "Content-Length: " + body.length()) + body;
    }

    private String tokenOfSubscribe() {
        String callback = rig.speaker(1).requests().stream().filter(request -> request.method().equals("SUBSCRIBE"))
            .reduce((first, last) -> last).orElseThrow().headers().get("callback");
        return callback.substring(callback.indexOf("/notify/") + "/notify/".length(), callback.length() - 1);
    }

    /** Sends a NOTIFY, and returns once the listener has handed it over and what that set going has run. */
    private int post(String request) {
        int status;
        try (RawHttp http = new RawHttp(eventing.port())) {
            status = http.send(request).status();
        }
        Eventually.await("the event to be handed over", eventing::listenerIdle);
        gate.drain();
        return status;
    }

    private void ensure(LinkKey link, InetSocketAddress speaker, long epoch) {
        eventing.subscriptions().ensure(link, speaker, epoch);
        gate.drain();
    }

    /** Passes the time a second at a time, running after each what it set going. */
    private void advance(Duration time) {
        gate.drain();
        for (long second = 0; second < time.toSeconds(); second++) {
            scheduler.advance(Duration.ofSeconds(1));
            gate.drain();
        }
    }

    @Test
    void withEventingOnTheTopologyAndTheFavouritesAreNotCertainBeforeASubscriptionIsLive() {
        listening();

        assertThat(rig.heard.marks).containsExactly("lost topology", "lost favourites");
        assertThat(rig.heard.lostAt).containsExactly(Long.MAX_VALUE);
    }

    @Test
    void aListeningLinkSubscribesWithItsOwnCallbackAndAppliesWhatTheSpeakerSends() {
        listening();
        assertThat(eventing.off()).isFalse();
        assertThat(eventing.silent()).isFalse();
        assertThat(eventing.listenerLiveness()).isEqualTo(Liveness.OK);
        ensure(key, rig.speaker(1).address(), 1);
        String callback = rig.speaker(1).requests().get(0).headers().get("callback");
        assertThat(callback).startsWith("<http://" + InetAddress.getLoopbackAddress().getHostAddress() + ":"
            + eventing.port() + "/notify/");
        assertThat(post(notify(SID, 0, Fixtures.text("propertyset/propertyset-lastchange.xml")))).isEqualTo(200);
        assertThat(rig.heard.reports).isNotEmpty();
        assertThat(rig.heard.reports.get(0).transport()).isEqualTo(TransportState.PLAYING);
        assertThat(rig.applied.get(key)).isEqualTo(1);
    }

    @Test
    void aNotifyTooLargeForTheCapIsAGapAndRequestsAFullRead() {
        listening();
        ensure(key, rig.speaker(1).address(), 1);
        String host = InetAddress.getLoopbackAddress().getHostAddress() + ":" + eventing.port();
        String request = RawHttp.request("NOTIFY", "/notify/" + tokenOfSubscribe(), "Host: " + host,
            "NT: upnp:event", "NTS: upnp:propchange", "SID: " + SID, "SEQ: 0",
            "Content-Length: " + (256 * 1024 + 1));
        // what was marked before the subscription was held is not what this is about
        rig.heard.marks.clear();
        assertThat(post(request)).isEqualTo(413);
        assertThat(reads).containsExactly(key);
        assertThat(rig.heard.marks).as("lost by an oversized NOTIFY").containsExactly("lost AV_TRANSPORT");
    }

    @Test
    void aSubscriptionThatNeverDeliversIsReadInFullAndTheHouseholdIsToldItIsSilentUntilAnEventComes() {
        listening();
        ensure(key, rig.speaker(1).address(), 1);
        advance(Duration.ofSeconds(10));
        assertThat(reads).containsExactly(key);
        assertThat(eventing.silent()).isTrue();
        assertThat(rig.heard.households.get()).isEqualTo(1);
        post(notify(SID, 0, Fixtures.text("propertyset/propertyset-lastchange.xml")));
        assertThat(rig.heard.households.get()).isEqualTo(2);
        assertThat(eventing.silent()).isFalse();
    }

    @Test
    void aRefusedSubscribeMakesTheHouseholdSilentAndALaterGrantPlusItsFirstEventClearsIt() {
        rig.speaker(1).once(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Answer(500, ""));
        listening();
        assertThat(eventing.silent()).isFalse();

        ensure(key, rig.speaker(1).address(), 1);
        assertThat(eventing.silent()).as("refused: no events can arrive").isTrue();
        assertThat(rig.heard.households.get()).isEqualTo(1);

        advance(Duration.ofSeconds(1));
        assertThat(eventing.subscriptions().activeCount()).isEqualTo(1);
        assertThat(eventing.silent()).as("granted, but nothing heard yet").isTrue();

        post(notify(SID, 0, Fixtures.text("propertyset/propertyset-lastchange.xml")));
        assertThat(rig.heard.households.get()).isEqualTo(2);
        assertThat(eventing.silent()).isFalse();
    }

    @Test
    void theFirstEventOfTheSidARenewalMovesToIsStoodByThoughItCameBeforeTheAnswer() {
        listening();
        ensure(key, rig.speaker(1).address(), 1);
        String lastChange = Fixtures.text("propertyset/propertyset-lastchange.xml");
        post(notify(SID, 0, lastChange));
        String moved = "uuid:FAKE-SID-2";
        rig.speaker(1).always(FakeSpeaker.subscribe(PATH), granted(moved, 1800));
        // the lease is renewed at four fifths of it: the renewal starts, and its call is held before it is sent
        advance(Duration.ofSeconds(1439));
        gate.holdAfter(1);
        scheduler.advance(Duration.ofSeconds(1));
        gate.awaitHeld(1);
        assertThat(rig.speaker(1).requests()).hasSize(1);

        assertThat(post(notify(moved, 0, lastChange))).isEqualTo(200);
        gate.runNext();

        assertThat(rig.speaker(1).requests()).hasSize(2);
        assertThat(rig.sources.unheard(key)).isFalse();
    }

    @Test
    void anEventThatComesBeforeItsSubscribeIsAnsweredIsStoodByOnceItIs() throws InterruptedException {
        listening();
        FakeSpeaker speaker = rig.speaker(1);
        CountDownLatch answer = speaker.gate();
        speaker.always(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Held(answer, granted(SID, 1800)));
        gate.open();
        eventing.subscriptions().ensure(key, speaker.address(), 1);
        speaker.awaitRequest();
        assertThat(post(notify(SID, 0, Fixtures.text("propertyset/propertyset-lastchange.xml")))).isEqualTo(200);
        assertThat(rig.sources.unheard(key)).isTrue();

        answer.countDown();

        Eventually.await("the event to be applied", () -> !rig.sources.unheard(key));
    }

    @Test
    void theFirstEventOfASubscriptionSaidToBeSilentIsStoodBy() {
        listening();
        ensure(key, rig.speaker(1).address(), 1);
        advance(TestTimings.normal().initialEventWait());
        assertThat(eventing.silent()).isTrue();

        post(notify(SID, 0, Fixtures.text("propertyset/propertyset-lastchange.xml")));

        assertThat(eventing.silent()).isFalse();
        assertThat(rig.sources.unheard(key)).isFalse();
    }

    @Test
    void shuttingDownUnsubscribesEverySidAndThenStopsTheListener() {
        listening();
        rig.speaker(1).always(FakeSpeaker.unsubscribe(PATH), new FakeSpeaker.Answer(200, ""));
        ensure(key, rig.speaker(1).address(), 1);
        gate.open();
        eventing.unsubscribeAll();
        assertThat(rig.speaker(1).requests()).extracting(FakeSpeaker.Recorded::method)
            .containsExactly("SUBSCRIBE", "UNSUBSCRIBE");
        assertThat(eventing.subscriptions().closed()).isTrue();
        assertThat(eventing.listenerLiveness()).isEqualTo(Liveness.OK);
        eventing.stopListener();
        assertThat(eventing.listenerLiveness().healthy()).isFalse();
    }

    @Test
    void withNoUsableLocalAddressEventingIsOffAndNothingIsSent() {
        eventing(Optional.empty(), new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
            target -> Optional.of(InetAddress.getLoopbackAddress()));
        try (LogCapture log = new LogCapture()) {
            eventing.start();
            assertThat(log.messages()).anyMatch(message -> message.startsWith("Eventing is off: the route's address"));
        }
        assertThat(eventing.off()).isTrue();
        assertThat(eventing.silent()).isTrue();
        assertThat(eventing.listenerLiveness()).isEqualTo(Liveness.OK);
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(rig.speaker(1).requests()).isEmpty();
    }

    @Test
    void aListenerThatCannotBindTurnsEventingOffAndForgetsTheOwnAddress() {
        eventing(Optional.of(Ip.doc(1)), new InetSocketAddress(Ip.doc(1), 0), target -> Optional.empty());
        try (LogCapture log = new LogCapture()) {
            eventing.start();
            assertThat(log.messages()).anyMatch(message -> message.startsWith("The NOTIFY listener could not start"));
        }
        assertThat(eventing.off()).isTrue();
        assertThat(addresses.isAcceptable(Ip.doc(1))).isTrue();
    }

    @Test
    void theAdvertiseAddressIsRefusedAsASpeakerWhileEventingRuns() {
        eventing(Optional.of(Ip.doc(1)), new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
            target -> Optional.empty());
        eventing.start();
        assertThat(addresses.isAcceptable(Ip.doc(1))).isFalse();
    }

    private String callbackOfSubscribe() {
        return rig.speaker(1).requests().stream().filter(request -> request.method().equals("SUBSCRIBE"))
            .findFirst().orElseThrow().headers().get("callback");
    }

    @Test
    void withNoAdvertiseAddressOrSeedTheLocalAddressIsChosenAgainTowardsTheFirstSpeakerBeforeTheFirstSubscribe() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        eventing(Optional.empty(), new InetSocketAddress(loopback, 0),
            target -> Optional.of(target.isMulticastAddress() ? Ip.doc(1) : Ip.doc(2)));
        eventing.start();
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(callbackOfSubscribe()).startsWith("<http://" + Ip.doc(2).getHostAddress() + ":");
        eventing.stopListener();
    }

    @Test
    void whenTheRouteToTheFirstSpeakerGivesNoUsableAddressTheFirstChoiceStaysAndItIsWarned() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        eventing(Optional.empty(), new InetSocketAddress(loopback, 0),
            target -> target.isMulticastAddress() ? Optional.of(Ip.doc(1)) : Optional.empty());
        eventing.start();
        try (LogCapture log = new LogCapture()) {
            ensure(key, rig.speaker(1).address(), 1);
            assertThat(log.messages()).anyMatch(message -> message.contains("gave no usable local address"));
        }
        assertThat(callbackOfSubscribe()).startsWith("<http://" + Ip.doc(1).getHostAddress() + ":");
        eventing.stopListener();
    }

    @Test
    void anAddressChosenTowardsASeedOrByAdvertiseIpIsNotChosenAgain() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        eventing(Optional.of(Ip.doc(1)), new InetSocketAddress(loopback, 0), target -> Optional.of(Ip.doc(2)));
        eventing.start();
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(callbackOfSubscribe()).startsWith("<http://" + Ip.doc(1).getHostAddress() + ":");
        eventing.stopListener();
    }

    @Test
    void aSeedMeansTheAddressIsChosenTowardsItAndNotChosenAgain() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.of(Ip.doc(1)),
            new InetSocketAddress(loopback, 0), List.of(new InetSocketAddress(Ip.doc(5), 1400)),
            TestTimings.normal(), TestPatience.SOCKET, Optional.empty());
        eventing = new Eventing(settings, rig.clocks, scheduler, gate, addresses, rig.health, rig.cache,
            rig.hub, reads::add, rig.applied, rig.told, rig.sources);
        eventing.start();
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(callbackOfSubscribe()).startsWith("<http://" + Ip.doc(1).getHostAddress() + ":");
        eventing.stopListener();
    }

    @Test
    void theAddressIsChosenAgainOnlyOnceEvenForLaterSubscribes() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        eventing(Optional.empty(), new InetSocketAddress(loopback, 0),
            target -> Optional.of(target.isMulticastAddress() ? Ip.doc(1) : Ip.doc(2)));
        eventing.start();
        ensure(key, rig.speaker(1).address(), 1);
        ensure(new LinkKey(rig.player(1), EventService.RENDERING_CONTROL),
            rig.speaker(1).address(), 1);
        assertThat(rig.speaker(1).requests().stream().filter(r -> r.method().equals("SUBSCRIBE"))
            .map(r -> r.headers().get("callback")))
            .allMatch(callback -> callback.startsWith("<http://" + Ip.doc(2).getHostAddress() + ":"));
        eventing.stopListener();
    }

    @Test
    void withNoTopologyYetTheFirstChoiceIsUsedAndTheChoiceIsStillOpen() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkSettings settings = new LinkSettings("", Optional.empty(),
            target -> Optional.of(target.isMulticastAddress() ? Ip.doc(1) : Ip.doc(2)),
            new InetSocketAddress(loopback, 0), List.of(), TestTimings.normal(), TestPatience.SOCKET,
            Optional.empty());
        eventing = new Eventing(settings, rig.clocks, scheduler, gate, addresses, rig.health,
            new TopologyCache(topology -> { }), rig.hub, reads::add, rig.applied, rig.told, rig.sources);
        eventing.start();
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(callbackOfSubscribe()).startsWith("<http://" + Ip.doc(1).getHostAddress() + ":");
        eventing.stopListener();
    }

    @Test
    void whenEventingIsOffNoSubscribeIsSentAndNothingIsChosenAgain() {
        eventing(Optional.empty(), new InetSocketAddress(InetAddress.getLoopbackAddress(), 0),
            target -> Optional.empty());
        eventing.start();
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(rig.speaker(1).requests()).isEmpty();
    }

    @Test
    void whenTheListenerHasStoppedNoSubscribeIsSent() {
        listening();
        eventing.stopListener();
        ensure(key, rig.speaker(1).address(), 1);
        assertThat(rig.speaker(1).requests()).isEmpty();
    }

    @Test
    void aSubscriptionGivenUpMarksItsSourceAsLost() {
        listening();
        ensure(key, rig.speaker(1).address(), 1);
        rig.heard.marks.clear();

        eventing.subscriptions().sync(Map.of(), Set.of());

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT");
    }
}
