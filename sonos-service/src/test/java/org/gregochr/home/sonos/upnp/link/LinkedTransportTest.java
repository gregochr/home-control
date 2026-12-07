package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class LinkedTransportTest {

    private LinkRig rig;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private static <T> T value(CallResult<T> result) {
        assertThat(result).isInstanceOf(CallResult.Ok.class);
        return ((CallResult.Ok<T>) result).value();
    }

    @Test
    void theTopologyIsWhatTheCacheHolds() {
        assertThat(rig.transport.topology()).contains(rig.cache.current().orElseThrow());
        assertThat(rig.transport.topology().orElseThrow().players()).hasSize(2);
    }

    @Test
    void theModelIsReadFromThePlayersDescriptionAndFeedsItsHealth() {
        rig.speaker(1).answer(FakeSpeaker.get("/xml/device_description.xml"),
            Fixtures.text("device-description.xml"));

        assertThat(value(rig.transport.model(rig.player(1), rig.later()))).isEqualTo("Fake Player One");
        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void everySingleCallGoesToTheRoomsOwnPlayerAndFeedsItsHealth() {
        assertThat(rig.transport.status(rig.player(1)).online()).isFalse();
        assertThat(value(rig.transport.transportInfo(rig.player(1), rig.later()))).isEqualTo(TransportState.PLAYING);
        assertThat(value(rig.transport.volume(rig.player(1), rig.later()))).isEqualTo(25);
        assertThat(value(rig.transport.mute(rig.player(1), rig.later()))).isTrue();
        assertThat(value(rig.transport.outputFixed(rig.player(1), rig.later()))).isFalse();
        PlayerReport media = value(rig.transport.mediaInfo(rig.player(1), rig.later()));
        assertThat(media.avTransportUri()).startsWith("x-rincon-queue");
        assertThat(value(rig.transport.positionInfo(rig.player(1), rig.later())).currentTrackUri())
            .isEqualTo("x-sonos-http:track%3a0000000000000000.mp3?sid=204&flags=8224&sn=1");
        value(rig.transport.play(rig.player(1), rig.later()));
        value(rig.transport.pause(rig.player(1), rig.later()));
        value(rig.transport.next(rig.player(1), rig.later()));
        value(rig.transport.previous(rig.player(1), rig.later()));
        value(rig.transport.setVolume(rig.player(1), 30, rig.later()));
        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        assertThat(rig.transport.status(rig.player(2)).online()).isFalse();
        assertThat(rig.speaker(2).requests()).isEmpty();
        assertThat(rig.speaker(1).requests()).hasSize(11);
    }

    @Test
    void theWritesOfTheTopologyCommandsGoToTheRoomsOwnPlayerAndFeedItsHealth() {
        String empty = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"/>";
        rig.speaker(1).answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        rig.speaker(1).answer("Play", Fixtures.text("soap/play-response.xml"));
        rig.speaker(1).answer("BecomeCoordinatorOfStandaloneGroup",
            Fixtures.text("soap/become-standalone-response.xml"));
        rig.speaker(1).answer("Browse", SoapAnswers.browseOf(empty, 0, 0));

        value(rig.transport.join(rig.player(1), rig.player(2), rig.later()));
        value(rig.transport.leave(rig.player(1), rig.later()));
        value(rig.transport.playStream(rig.player(1), new StreamTarget("https://h.example.com/a", "Stream 1"),
            rig.later()));
        assertThat(value(rig.transport.playFavourite(rig.player(1), "unknown", rig.later())).kind())
            .isEqualTo(FavouritePlay.Kind.GONE);

        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
        assertThat(rig.speaker(2).requests()).isEmpty();
    }

    @Test
    void aTopologyReadIsNumberedPublishedAndTold() {
        long before = rig.cache.current().orElseThrow().readSeq();
        Topology first = value(rig.transport.readTopology(rig.player(1), rig.later()));
        assertThat(first.readSeq()).isGreaterThan(before);
        assertThat(rig.cache.current()).contains(first);
        assertThat(rig.cache.startRead()).isGreaterThan(first.readSeq());
        assertThat(rig.heard.topologies).hasSize(2);
        assertThat(rig.count("GetZoneGroupState")).isEqualTo(1);
    }

    @Test
    void aTopologyReadThatFailsPublishesNothing() {
        rig.speaker(1).fail("GetZoneGroupState", 500, "");
        Topology held = rig.cache.current().orElseThrow();
        assertThat(rig.transport.readTopology(rig.player(1), rig.later()))
            .isEqualTo(new CallResult.BadAnswer<Topology>(Step.READ_TOPOLOGY, BadReason.UNPARSEABLE));
        assertThat(rig.cache.current()).contains(held);
        assertThat(rig.heard.topologies).hasSize(1);
    }

    @Test
    void anOlderReadNeverOverwritesANewerOneWhateverOrderTheyFinishIn() {
        long slow = rig.cache.startRead();
        value(rig.transport.readTopology(rig.player(1), rig.later()));
        Topology newer = rig.cache.current().orElseThrow();
        assertThat(rig.cache.offer(newer.withReadSeq(slow))).isFalse();
        assertThat(rig.cache.current()).contains(newer);
    }

    @Test
    void aCallToAPlayerThatRefusesConnectionsTriggersABackgroundTopologyRead() {
        rig.speaker(1).close();
        CallResult<TransportState> result = rig.transport.transportInfo(rig.player(1), rig.later());
        assertThat(result).isInstanceOf(CallResult.Unreachable.class);
        assertThat(((CallResult.Unreachable<TransportState>) result).step()).isEqualTo(Step.TRANSPORT_INFO);
        assertThat(rig.topologyTriggers.get()).isEqualTo(1);
        assertThat(rig.transport.status(rig.player(1)).online()).isFalse();
    }

    @Test
    void aTopologyReadThatCannotConnectDoesNotTriggerAnother() {
        rig.speaker(1).close();
        CallResult<Topology> result = rig.transport.readTopology(rig.player(1), rig.later());
        assertThat(result).isInstanceOf(CallResult.Unreachable.class);
        assertThat(((CallResult.Unreachable<Topology>) result).step()).isEqualTo(Step.READ_TOPOLOGY);
        assertThat(rig.topologyTriggers.get()).isZero();
    }

    @Test
    void favouritesWithNoAnchorAreUnreachable() {
        CallResult<List<Favourite>> result = rig.transport.favourites(rig.later());
        assertThat(result).isEqualTo(new CallResult.Unreachable<List<Favourite>>(Reason.NO_ROUTE, Step.BROWSE));
        assertThat(rig.speaker(1).requests()).isEmpty();
    }

    @Test
    void favouritesAreReadFromTheAnchor() {
        String empty = "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"/>";
        rig.speaker(2).answer("Browse", SoapAnswers.browseOf(empty, 0, 0));
        rig.anchor = Optional.of(rig.player(2));
        assertThat(value(rig.transport.favourites(rig.later()))).isEmpty();
        assertThat(rig.count("Browse")).isEqualTo(1);
        assertThat(rig.speaker(2).requests()).hasSize(1);
        assertThat(value(rig.transport.favourites(rig.player(2), rig.later()))).isEmpty();
    }

    @Test
    void refreshAsksForAFullReadOfTheService() {
        rig.transport.refresh(rig.player(1), EventService.RENDERING_CONTROL);
        assertThat(rig.refreshes).containsExactly(new LinkKey(rig.player(1), EventService.RENDERING_CONTROL));
    }

    @Test
    void statusHouseholdAndDeviceStatusAreWhatTheLinkSupplies() {
        assertThat(rig.transport.household().playersFound()).isZero();
        assertThat(rig.transport.status().players()).isZero();
    }

    @Test
    void aListenerAddedLaterHearsTheNextChange() {
        LinkRig.Heard later = new LinkRig.Heard();
        rig.transport.addListener(later);
        value(rig.transport.readTopology(rig.player(1), rig.later()));
        assertThat(later.topologies).hasSize(1);
    }

    @Test
    void aSubscribeHeldAtASpeakerDoesNotDelayATopologyRead() throws Exception {
        CountDownLatch gate = rig.speaker(2).gate();
        for (EventService service : EventService.values()) {
            rig.speaker(2).always(FakeSpeaker.subscribe(GenaClient.path(service)),
                new Held(gate, SubHarness.granted("uuid:FAKE-SID-2", 1800)));
            rig.speaker(1).always(FakeSpeaker.subscribe(GenaClient.path(service)),
                SubHarness.granted("uuid:FAKE-SID-1", 1800));
        }
        ManualScheduler scheduler = new ManualScheduler(rig.clock);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
             GenaClient gena = new GenaClient(Clock.systemUTC(), TestPatience.NETWORK, 1000)) {
            SubscriptionManager manager = new SubscriptionManager(gena, rig.clock, scheduler, pool,
                TestTimings.normal(), rig.health, new SubscriptionManager.Owner() {
                    @Override
                    public Optional<String> callbackBase() {
                        return Optional.of(SubHarness.BASE);
                    }

                    @Override
                    public Lane.Sink sinkFor(LinkKey key) {
                        return new SubHarness.Sink();
                    }

                    @Override
                    public void fullRead(LinkKey key) {
                        // not of interest
                    }

                    @Override
                    public void silenceChanged() {
                        // not of interest
                    }
                });
            LinkReactions reactions = new LinkReactions(rig.health, rig.cache, manager, pool, key -> { },
                player -> { });
            Topology topology = rig.cache.current().orElseThrow();
            rig.health.reachable(rig.player(1));
            rig.health.reachable(rig.player(2));
            reactions.topologyChanged(topology);
            Eventually.await("a subscribe held at the speaker", () -> manager.inFlight() > 0
                && rig.speaker(2).requests().stream().anyMatch(r -> "SUBSCRIBE".equals(r.method())));
            Topology read = value(rig.transport.readTopology(rig.player(1), rig.later()));
            assertThat(read.players()).hasSize(2);
            assertThat(manager.inFlight()).isPositive();
            gate.countDown();
            Eventually.await("the subscribes to finish", () -> manager.inFlight() == 0);
            manager.closeAndUnsubscribe();
        }
    }
}
