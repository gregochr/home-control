package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A read that loses nothing new, and a read that fails while only a read can restore its source (ADR-0045). */
class SourceRowsRetryTest {

    private static final String SID = "uuid:FAKE-SID-1";

    private LinkRig rig;
    private FullReads reads;
    private EventProcessor processor;
    private LinkKey av;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
        reads = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, LinkRig.atOnce(key -> { }));
        processor = new EventProcessor(new LastChangeParser(new TransportStates()), rig.hub, rig.applied, rig.told,
            rig.sources, key -> { });
        av = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private static Lane.Event event(long seq) {
        return new Lane.Event(SID, seq, Fixtures.text("propertyset/propertyset-lastchange.xml"));
    }

    /** A read begun before the grant, with the new subscription's first event waiting in its lane. */
    private Lane firstEventHeldOverAReadBegunBeforeTheGrant(boolean lostInBetween) throws Exception {
        AtomicBoolean live = new AtomicBoolean();
        rig.sources.liveness(key -> live.get());
        rig.sources.lost(av);
        Lane lane = new Lane(10, Runnable::run, processor.sinkFor(av), true);
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> reads.read(av));
        rig.speaker(1).awaitRequest();
        lane.offer(lane.stamped(event(0)));
        if (lostInBetween) {
            rig.sources.lost(av);
        }
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        live.set(true);
        rig.heard.marks.clear();
        return lane;
    }

    @Test
    void aReadBegunBeforeTheGrantLosesNothingNewSoTheFirstEventStillRestores() throws Exception {
        firstEventHeldOverAReadBegunBeforeTheGrant(false).resolve(SID);

        assertThat(rig.sources.unheard(av)).isFalse();
        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT");
    }

    @Test
    void aRealLossWhileTheFirstEventWaitsIsNotMadeUpByIt() throws Exception {
        firstEventHeldOverAReadBegunBeforeTheGrant(true).resolve(SID);

        assertThat(rig.sources.unheard(av)).isTrue();
        assertThat(rig.heard.marks).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(value = EventService.class, names = {"AV_TRANSPORT", "ZONE_GROUP_TOPOLOGY"})
    void aFailedReadOfALostSourceWithALiveSubscriptionIsAskedAgainUntilItIsAnswered(EventService service) {
        LinkKey key = new LinkKey(rig.player(1), service);
        String action = service == EventService.AV_TRANSPORT ? "GetTransportInfo" : "GetZoneGroupState";
        String answer = service == EventService.AV_TRANSPORT ? Fixtures.text("soap/transport-info.xml")
            : ZoneXml.answer(Map.of(1, rig.speaker(1).address().getPort(), 2, rig.speaker(2).address().getPort()), 1,
                2);
        rig.speaker(1).always(action, new Answer(500, "", Map.of()));
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        AtomicReference<FullReads> asking = new AtomicReference<>();
        asking.set(new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, new ReadAgain(k -> asking.get().read(k), waits::schedule, k -> true,
                Duration.ofSeconds(1), Duration.ofMinutes(1))));
        rig.sources.lost(key);

        asking.get().read(key);
        rig.speaker(1).always(action, new Answer(200, answer, Map.of()));
        waits.advance(Duration.ofSeconds(1));

        assertThat(rig.sources.unheard(key)).isFalse();
    }

    @Test
    void aReadOfALostSourceThatRunsOutOfTimePartWayIsAskedAgain() throws Exception {
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        rig.speaker(1).always("GetMediaInfo", new Answer(200, Fixtures.text("soap/media-info.xml"), Map.of()));
        rig.speaker(1).always("GetPositionInfo",
            new Answer(200, Fixtures.text("soap/position-info.xml"), Map.of()));
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        AtomicReference<FullReads> asking = new AtomicReference<>();
        asking.set(new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, new ReadAgain(k -> asking.get().read(k), waits::schedule, k -> true,
                Duration.ofSeconds(1), Duration.ofMinutes(1))));
        rig.sources.lost(av);
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> asking.get().read(av));
        rig.speaker(1).awaitRequest();

        // the first answer comes only once the whole time of the read is gone
        rig.clock.advance(Duration.ofMinutes(1));
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.speaker(1).requests()).as("nothing more is sent once there is no time left").hasSize(1);
        assertThat(rig.sources.unheard(av)).isTrue();
        waits.advance(Duration.ofSeconds(1));
        assertThat(rig.speaker(1).requests()).hasSize(4);
        assertThat(rig.sources.unheard(av)).isFalse();
    }

    @Test
    void anAnswerStartsTheWaitOverAndAFailureOfASourceNotLostIsNotAskedAgain() {
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        AtomicReference<FullReads> asking = new AtomicReference<>();
        asking.set(new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, new ReadAgain(k -> asking.get().read(k), waits::schedule, k -> true,
                Duration.ofSeconds(1), Duration.ofMinutes(1))));
        Answer good = new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of());
        Answer bad = new Answer(500, "", Map.of());
        rig.speaker(1).always("GetTransportInfo", bad);

        asking.get().read(av);
        assertThat(waits.pendingTasks()).as("nothing was lost, so the sweep will do").isZero();

        rig.sources.lost(av);
        asking.get().read(av);
        rig.speaker(1).always("GetTransportInfo", good);
        waits.advance(Duration.ofSeconds(1));
        assertThat(rig.sources.unheard(av)).isFalse();

        rig.sources.lost(av);
        rig.speaker(1).always("GetTransportInfo", bad);
        asking.get().read(av);
        rig.speaker(1).always("GetTransportInfo", good);
        waits.advance(Duration.ofSeconds(1));
        assertThat(rig.sources.unheard(av)).as("the first wait again, not the second").isFalse();
    }

    @Test
    void anAnsweredReadOfTheTopologyStartsTheWaitOverToo() {
        LinkKey key = new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY);
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        AtomicReference<FullReads> asking = new AtomicReference<>();
        ReadAgain again = new ReadAgain(k -> asking.get().read(k), waits::schedule, k -> true,
            Duration.ofSeconds(1), Duration.ofMinutes(1));
        // as the link wires it: every answered read of the grouping is told there, whoever made it
        rig.transport.looksAtAnAnsweredGrouping(from -> again.answered(key));
        asking.set(new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, again));
        Answer good = new Answer(200, ZoneXml.answer(Map.of(1, rig.speaker(1).address().getPort(), 2,
            rig.speaker(2).address().getPort()), 1, 2), Map.of());

        for (int loss = 0; loss < 2; loss++) {
            rig.speaker(1).always("GetZoneGroupState", new Answer(500, "", Map.of()));
            rig.sources.lost(key);
            asking.get().read(key);
            rig.speaker(1).always("GetZoneGroupState", good);
            waits.advance(Duration.ofSeconds(1));
            assertThat(rig.sources.unheard(key)).as("the first wait, each time").isFalse();
        }
    }
}
