package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A loss a subscription's change makes is counted in the step that decides it (ADR-0045): a word that is newer than
 * what was missed, arriving as the loss is told, is not taken back by it. Each test sends that word, from another
 * thread, just as the link is told of the loss: it arrives first unless the step holds it off.
 */
class SubscriptionLossOrderTest {

    private static final String PATH = GenaClient.path(EventService.AV_TRANSPORT);
    private static final String SID = "uuid:FAKE-SID-1";
    private static final String NEXT_SID = "uuid:FAKE-SID-2";
    private static final String QUEUE_SOURCE = "x-sonosapi-stream:s0001?sid=254";

    private final LinkRig rig = new LinkRig(1);
    private final LinkKey key = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
    private final FakeSpeaker speaker = rig.speaker(1);
    private final RecordingReports sink = new RecordingReports();
    private final GenaClient gena = new GenaClient(TestPatience.SOCKET, 1_000_000);
    private final EventProcessor processor = new EventProcessor(new LastChangeParser(new TransportStates()), rig.hub,
        rig.applied, rig.told, rig.sources, ignored -> { });
    private SubscriptionManager manager;
    /** Sent from another thread the next time the link is told of a loss. */
    private volatile Runnable meanwhile;
    /** Run the next time the manager asks for a full read. */
    private volatile Runnable onRead;
    private volatile Thread other;
    /** Whether {@link #meanwhile} waits for a gap, and not for the first loss. */
    private boolean atTheGap;
    /** Run once, straight after the next loss is counted. */
    private volatile Runnable afterLoss;
    /** Holds the lane at an event after its first, so that what follows waits in it. */
    private final CountDownLatch applying = new CountDownLatch(1);
    private volatile boolean holdApply;

    @BeforeEach
    void start() {
        speaker.always(FakeSpeaker.subscribe(PATH), SubHarness.granted(SID, 1800));
        speaker.always(FakeSpeaker.unsubscribe(PATH), new FakeSpeaker.Answer(200, ""));
        RoomStates states = new RoomStates(rig.transport, sink, TestSettings.pinned(Map.of(), Map.of()),
            StateLock.plain());
        states.start();
        rig.hub.add(states);
        states.topologyChanged(rig.cache.current().orElseThrow());
        rig.health.track(key.player());
        rig.health.reachable(key.player(), rig.health.mark(key.player()));
        manager = new SubscriptionManager(gena, rig.clocks, new ManualScheduler(rig.clock), Runnable::run,
            TestTimings.normal(), rig.health, owner());
        rig.sources.liveness(manager::live);
        manager.ensure(key, speaker.address(), 1);
    }

    @AfterEach
    void stop() {
        rig.close();
        gena.close();
    }

    private SubscriptionOwner owner() {
        return new SubscriptionOwner() {
            @Override
            public Optional<String> callbackBase() {
                return Optional.of(SubHarness.BASE);
            }

            @Override
            public Lane.Sink sinkFor(LinkKey of) {
                return heldSink(processor.sinkFor(of));
            }

            @Override
            public void fullRead(LinkKey of) {
                Runnable now = onRead;
                onRead = null;
                if (now != null) {
                    now.run();
                }
            }

            @Override
            public long lost(LinkKey of) {
                if (!atTheGap) {
                    sendMeanwhile();
                }
                long now = rig.sources.lost(of);
                Runnable then = afterLoss;
                afterLoss = null;
                if (then != null) {
                    then.run();
                }
                return now;
            }

            @Override
            public void silenceChanged() {
            }
        };
    }

    /** The processor's sink, held where a test asks, and sending what waits for a gap. */
    private Lane.Sink heldSink(Lane.Sink real) {
        return new Lane.Sink() {
            @Override
            public long losses() {
                return real.losses();
            }

            @Override
            public void apply(Lane.Event event) {
                if (holdApply) {
                    holdApply = false;
                    awaitRelease();
                }
                real.apply(event);
            }

            @Override
            public void gap() {
                sendMeanwhile();
                real.gap();
            }
        };
    }

    private void awaitRelease() {
        try {
            assertThat(applying.await(TestPatience.PATIENCE.toMillis(), TimeUnit.MILLISECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void sendMeanwhile() {
        Runnable word = meanwhile;
        if (word == null) {
            return;
        }
        meanwhile = null;
        Thread sender = Thread.ofPlatform().start(word);
        other = sender;
        WatchingReports.awaitTrue("the word to arrive, or to be held off",
            () -> !sender.isAlive() || sender.getState() == Thread.State.BLOCKED);
    }

    private void joined(Thread thread) throws InterruptedException {
        thread.join(TestPatience.NETWORK.toMillis());
        assertThat(thread.isAlive()).isFalse();
    }

    private List<FakeSpeaker.Recorded> subscribes() {
        return speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")
            && request.headers().containsKey("callback")).toList();
    }

    /** An event naming what the queue was filled from, to the subscription last asked for. */
    private void names(String sid, long seq) {
        String callback = subscribes().getLast().headers().get("callback");
        String token = callback.substring(callback.indexOf("/notify/") + "/notify/".length(), callback.length() - 1);
        manager.deliver(token, new Lane.Event(sid, seq, LossSpeaker.playingFrom(QUEUE_SOURCE)));
    }

    /** The subscription is asked for again, by whoever is first, and the new one sends its first event. */
    private void replaced() {
        manager.ensure(key, speaker.address(), 1);
        WatchingReports.awaitTrue("the next SUBSCRIBE", () -> subscribes().size() == 2);
        names(NEXT_SID, 0);
    }

    private void heardAndThenGranting(String sid) {
        names(SID, 0);
        assertStoodBy();
        speaker.always(FakeSpeaker.subscribe(PATH), SubHarness.granted(sid, 1800));
    }

    private RoomState room() {
        return sink.latest().values().stream().filter(RoomState.class::isInstance).map(RoomState.class::cast)
            .findFirst().orElseThrow();
    }

    private void assertStoodBy() {
        assertThat(rig.sources.unheard(key)).isFalse();
        assertThat(room().unknown().names()).doesNotContain("item", "playback");
    }

    @Test
    void aFirstEventThatArrivesAsTheSilenceIsFoundIsKept() {
        onRead = () -> names(SID, 0);

        manager.checkInitial(key, manager.generationOf(key));

        assertStoodBy();
    }

    @Test
    void aFirstEventThatArrivesBeforeTheSilenceIsToldIsKept() throws InterruptedException {
        meanwhile = () -> names(SID, 0);

        manager.checkInitial(key, manager.generationOf(key));

        joined(other);
        assertStoodBy();
    }

    @Test
    void whatReplacesAnExpiredSubscriptionIsNotTakenBack() throws InterruptedException {
        heardAndThenGranting(NEXT_SID);
        rig.clock.advance(Duration.ofSeconds(3600));
        meanwhile = this::replaced;

        manager.sweep();

        joined(other);
        assertStoodBy();
    }

    @Test
    void whatReplacesARefusedRenewalIsNotTakenBack() throws InterruptedException {
        heardAndThenGranting(NEXT_SID);
        speaker.once(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Answer(412, ""));
        meanwhile = this::replaced;

        manager.renew(key, manager.generationOf(key));

        joined(other);
        assertStoodBy();
    }

    @Test
    void whatReplacesADroppedSubscriptionIsNotTakenBack() throws InterruptedException {
        heardAndThenGranting(NEXT_SID);
        meanwhile = this::replaced;

        manager.sync(Map.of(), Set.of());

        joined(other);
        assertStoodBy();
    }

    @Test
    void theEventsThrownAwayWithARefusedSubscribeTakeNothingFromTheNextOne() throws InterruptedException {
        manager.sync(Map.of(), Set.of());
        CountDownLatch gate = new CountDownLatch(1);
        speaker.once(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(403, "")));
        Thread asking = Thread.ofPlatform().start(() -> manager.ensure(key, speaker.address(), 1));
        WatchingReports.awaitTrue("the SUBSCRIBE", () -> subscribes().size() == 2);
        names(SID, 0);
        speaker.always(FakeSpeaker.subscribe(PATH), SubHarness.granted(NEXT_SID, 1800));
        meanwhile = () -> {
            manager.ensure(key, speaker.address(), 1);
            WatchingReports.awaitTrue("the next SUBSCRIBE", () -> subscribes().size() == 3);
            names(NEXT_SID, 0);
        };

        gate.countDown();

        joined(asking);
        joined(other);
        assertStoodBy();
    }

    @Test
    void theEventsStillWaitingInAnExpiredSubscriptionTakeNothingFromTheNextOne() throws InterruptedException {
        heardAndThenGranting(NEXT_SID);
        holdApply = true;
        Thread draining = Thread.ofPlatform().start(() -> names(SID, 1));
        WatchingReports.awaitTrue("the lane to be held", () -> !holdApply);
        names(SID, 2);
        rig.clock.advance(Duration.ofSeconds(3600));
        atTheGap = true;
        meanwhile = this::replaced;

        manager.sweep();

        joined(other);
        assertStoodBy();
        applying.countDown();
        joined(draining);
    }

    @Test
    void whatIsSaidAfterARenewalGrantedLateIsKept() throws InterruptedException {
        names(SID, 0);
        speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport", "<CurrentURI>"
            + "x-rincon-queue:RINCON_00000000000101400#0</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"));
        rig.clock.advance(Duration.ofSeconds(3600));
        meanwhile = () -> names(SID, 1);

        manager.renew(key, manager.generationOf(key));
        joined(other);
        new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker, TestPatience.SOCKET,
            LinkRig.atOnce(ignored -> { })).read(key);

        assertStoodBy();
    }

    @Test
    void anotherSidsEventThrownAwayAtTheGrantIsNoLossOfThisSubscription() throws InterruptedException {
        manager.sync(Map.of(), Set.of());
        CountDownLatch gate = new CountDownLatch(1);
        speaker.once(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Held(gate, SubHarness.granted(SID, 1800)));
        Thread asking = Thread.ofPlatform().start(() -> manager.ensure(key, speaker.address(), 1));
        WatchingReports.awaitTrue("the SUBSCRIBE", () -> subscribes().size() == 2);
        names(NEXT_SID, 0);
        names(SID, 0);

        gate.countDown();

        joined(asking);
        assertStoodBy();
    }

    /** Starts a renewal that the speaker does not answer until the gate is opened, when it grants a new SID. */
    private Thread renewing(CountDownLatch gate) {
        speaker.once(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Held(gate, SubHarness.granted(NEXT_SID, 1800)));
        long before = speaker.requests().stream().filter(request -> request.method().equals("SUBSCRIBE")).count();
        Thread renewal = Thread.ofPlatform().start(() -> manager.renew(key, manager.generationOf(key)));
        WatchingReports.awaitTrue("the renewal", () -> speaker.requests().stream()
            .filter(request -> request.method().equals("SUBSCRIBE")).count() > before);
        return renewal;
    }

    private void assertGivenButNotStoodBy() {
        assertThat(room().playback()).as("the values are given").isNotNull();
        assertThat(room().unknown().names()).contains("item").doesNotContain("playback");
    }

    /** The player answers again, and a read says all a read can. */
    private void readAgain() {
        new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker, TestPatience.SOCKET,
            LinkRig.atOnce(ignored -> { })).read(key);
    }

    @Test
    void anEventHeldForANewSidStillRestoresWhereNothingWasLostSinceItArrived() throws InterruptedException {
        names(SID, 0);
        CountDownLatch gate = new CountDownLatch(1);
        Thread renewal = renewing(gate);
        names(NEXT_SID, 0);

        gate.countDown();

        joined(renewal);
        assertStoodBy();
    }

    @Test
    void anEventHeldForALateRenewalStillRestores() throws InterruptedException {
        names(SID, 0);
        CountDownLatch gate = new CountDownLatch(1);
        rig.clock.advance(Duration.ofSeconds(3600));
        Thread renewal = renewing(gate);
        names(NEXT_SID, 0);

        gate.countDown();

        joined(renewal);
        assertStoodBy();
    }

    @Test
    void anEventHeldThroughALossIsNotRestampedPastIt() throws InterruptedException {
        names(SID, 0);
        CountDownLatch gate = new CountDownLatch(1);
        Thread renewal = renewing(gate);
        names(NEXT_SID, 0);
        rig.sources.silenced(List.of(key.player()), false);
        readAgain();

        gate.countDown();

        joined(renewal);
        readAgain();
        assertGivenButNotStoodBy();
    }

    @Test
    void anEventHeldBeforeTheHeldOnesOverflowedIsNotRestampedPastThatLoss() throws InterruptedException {
        names(SID, 0);
        CountDownLatch gate = new CountDownLatch(1);
        Thread renewal = renewing(gate);
        for (long seq = 0; seq <= TestTimings.normal().laneCapacity(); seq++) {
            names(NEXT_SID, seq);
        }

        gate.countDown();

        joined(renewal);
        readAgain();
        assertGivenButNotStoodBy();
    }

    @Test
    void aLossBetweenALateRenewalsOwnLossesIsNotPassedOverEither() throws InterruptedException {
        names(SID, 0);
        CountDownLatch gate = new CountDownLatch(1);
        rig.clock.advance(Duration.ofSeconds(3600));
        Thread renewal = renewing(gate);
        names(NEXT_SID, 0);
        afterLoss = () -> rig.sources.silenced(List.of(key.player()), false);

        gate.countDown();

        joined(renewal);
        readAgain();
        assertGivenButNotStoodBy();
    }

    @Test
    void theFirstEventOfANewSidIsKept() throws InterruptedException {
        heardAndThenGranting(NEXT_SID);
        meanwhile = () -> names(NEXT_SID, 0);

        manager.renew(key, manager.generationOf(key));

        joined(other);
        assertStoodBy();
    }
}
