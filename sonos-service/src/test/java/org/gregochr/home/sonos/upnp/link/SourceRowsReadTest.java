package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The rows of ADR-0045's table that say what restores a source, and the losses the events themselves show. */
class SourceRowsReadTest {

    private static final String SID = "uuid:FAKE-SID-1";

    private LinkRig rig;
    private FullReads reads;
    private EventProcessor processor;
    private LinkKey av;
    private LinkKey rc;

    @BeforeEach
    void start() {
        rig = new LinkRig(1, 2);
        reads = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, key -> { });
        processor = new EventProcessor(new LastChangeParser(new TransportStates()), rig.hub, rig.applied, rig.told,
            rig.sources, key -> { });
        av = new LinkKey(rig.player(1), EventService.AV_TRANSPORT);
        rc = new LinkKey(rig.player(1), EventService.RENDERING_CONTROL);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private Lane lane(LinkKey key) {
        Lane lane = new Lane(10, Runnable::run, processor.sinkFor(key), false);
        lane.resolve(SID);
        return lane;
    }

    private static Lane.Event event(long seq) {
        return new Lane.Event(SID, seq, Fixtures.text("propertyset/propertyset-lastchange.xml"));
    }

    @Test
    void restoredByAReadBegunAfterTheLoss() {
        rig.sources.lost(av);

        reads.read(av);

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "read AV_TRANSPORT");
    }

    @Test
    void notRestoredByAReadUnderWayAtTheLoss() throws Exception {
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> reads.read(av));
        rig.speaker(1).awaitRequest();

        rig.sources.lost(av);
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT");
        assertThat(rig.heard.reports).as("what it saw is still said").hasSize(1);
    }

    @Test
    void notRestoredByAReadUnderWayWhenThePlayerWentSilent() throws Exception {
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetVolume",
            new Held(gate, new Answer(200, Fixtures.text("soap/volume.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> reads.read(rc));
        rig.speaker(1).awaitRequest();

        rig.sources.silenced(rig.player(1));
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
    }

    @Test
    void restoredByTheFirstEventOfASubscriptionAndNotByAnOrdinaryOne() {
        Lane lane = lane(av);

        lane.offer(event(0));
        lane.offer(event(1));

        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT");
        assertThat(rig.heard.reports).hasSize(2);
    }

    @Test
    void lostByASequenceGapButNotByADuplicateOrAnOldOne() {
        Lane lane = lane(av);
        lane.offer(event(0));
        lane.offer(event(1));
        lane.offer(event(1));
        lane.offer(event(0));
        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT");

        lane.offer(event(3));

        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT", "lost AV_TRANSPORT");
    }

    @Test
    void aSequenceThatWrapsIsNoGap() {
        SeqTracker tracker = new SeqTracker();
        tracker.accept(0);
        // two leaps, each a gap, bring it to the last number but one
        tracker.accept(2147483647L);
        tracker.accept(4294967294L);
        assertThat(tracker.accept(4294967295L)).isEqualTo(SeqTracker.Verdict.APPLY);

        assertThat(tracker.accept(1)).isEqualTo(SeqTracker.Verdict.APPLY);
    }

    @Test
    void lostByAnUnreadableNotify() {
        processor.sinkFor(rc).apply(new Lane.Event(SID, 5, "<<not xml"));

        assertThat(rig.heard.marks).containsExactly("lost RENDERING_CONTROL");
    }

    @Test
    void lostOnTheTopologyAndTheFavouritesAsOnAPlayer() {
        processor.sinkFor(new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY)).gap();
        processor.sinkFor(new LinkKey(rig.player(1), EventService.CONTENT_DIRECTORY)).gap();

        assertThat(rig.heard.marks).containsExactly("lost topology", "lost favourites");
    }

    @Test
    void anEventThatArrivedBeforeALossButIsAppliedAfterItRestoresNothing() {
        List<Runnable> queued = new ArrayList<>();
        Lane lane = new Lane(10, queued::add, processor.sinkFor(av), false);
        lane.resolve(SID);
        lane.offer(event(0));

        rig.sources.lost(av);
        while (!queued.isEmpty()) {
            queued.remove(0).run();
        }

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT");
        assertThat(rig.heard.reports).hasSize(1);
    }

    @Test
    void aReadOvertakenByAnOrdinaryEventWhileTheSourceIsLostIsAskedForAgain() throws Exception {
        List<LinkKey> again = new CopyOnWriteArrayList<>();
        FullReads asking = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, again::add);
        Lane lane = lane(av);
        lane.offer(event(0));
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        rig.sources.lost(av);
        rig.heard.marks.clear();
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> asking.read(av));
        rig.speaker(1).awaitRequest();

        lane.offer(event(1));
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(again).containsExactly(av);
        assertThat(rig.heard.marks).isEmpty();

        asking.read(av);

        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT");
        assertThat(again).containsExactly(av);
    }

    @Test
    void theTopologyCountsAgainOnlyFromAReadBegunAfterTheLoss() throws Exception {
        LinkKey topology = new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY);
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetZoneGroupState", new Held(gate, new Answer(200,
            ZoneXml.answer(Map.of(1, rig.speaker(1).address().getPort(), 2, rig.speaker(2).address().getPort()), 1, 2),
            Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> reads.read(topology));
        rig.speaker(1).awaitRequest();

        rig.sources.lost(topology);
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        assertThat(rig.heard.lostAt).hasSize(1);
        long lostAt = rig.heard.lostAt.get(0);
        assertThat(rig.cache.current().orElseThrow().readSeq()).as("the read under way does not count")
            .isLessThan(lostAt);

        reads.read(topology);

        assertThat(rig.cache.current().orElseThrow().readSeq()).isGreaterThanOrEqualTo(lostAt);
    }

    @Test
    void changesDroppedBeforeTheListenersHeardThemLoseEverySource() {
        rig.sources.lostAll(rig.cache.current().orElseThrow(), rig.player(1));

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL",
            "lost AV_TRANSPORT", "lost RENDERING_CONTROL", "lost topology", "lost favourites");
    }

    @Test
    void aPlayerThatStopsAnsweringLosesWhatItPlaysAndItsSoundAndIsTold() {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        ManualClock clock = new ManualClock();
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), new ManualScheduler(clock),
            Runnable::run, SpeakerEndpointPolicy.production(), () -> null, () -> null);
        core.hub.add(rig.heard);
        PlayerId player = rig.player(1);
        core.health.track(player);
        core.health.reachable(player, core.health.mark(player));
        assertThat(rig.heard.marks).as("an answer loses nothing").isEmpty();
        rig.heard.statuses.clear();

        core.health.hardFailure(player, core.health.mark(player));

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
        assertThat(rig.heard.statuses).containsExactly(player);

        // and so does going silent to two checks in a row, which is offline by another road
        core.health.reachable(player, core.health.mark(player));
        rig.heard.marks.clear();
        core.health.silent(player, core.health.mark(player));
        clock.advance(PlayerHealth.SILENCE_APART);
        core.health.silent(player, core.health.mark(player));
        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
    }

    /** A live that answers each question with the next of these, then the last. */
    private void live(Boolean... answers) {
        Deque<Boolean> left = new ArrayDeque<>(List.of(answers));
        rig.sources.liveness(key -> left.size() > 1 ? left.removeFirst() : left.getFirst());
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false", "false, false"})
    void aReadOfAPlayerNotLiveAllTheWayThroughSaysItsSourceIsLost(boolean before, boolean after) {
        live(before, after);

        reads.read(av);

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT");
        assertThat(rig.heard.reports).hasSize(1);
    }

    @ParameterizedTest
    @CsvSource({"false, true", "true, false", "false, false"})
    void aReadOfTheTopologyNotLiveAllTheWayThroughRestoresNothing(boolean before, boolean after) {
        live(before, after);

        reads.read(new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(rig.heard.lostAt).isEmpty();
    }

    @Test
    void aReadOfTheTopologyMadeWhileLiveCountsFromItsOwnNumber() {
        long earlier = rig.cache.startRead();

        reads.read(new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(rig.heard.lostAt).hasSize(1);
        assertThat(rig.heard.lostAt.getFirst()).isGreaterThan(earlier)
            .isLessThan(rig.cache.current().orElseThrow().readSeq());
    }

    @Test
    void aReadOfTheTopologyThatFailsSaysItIsLost() {
        rig.speaker(1).fail("GetZoneGroupState", 500, "");

        reads.read(new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(rig.heard.marks).containsExactly("lost topology");
    }

    @Test
    void aReadOvertakenWhileNothingIsLostIsNotAskedForAgain() throws Exception {
        List<LinkKey> again = new CopyOnWriteArrayList<>();
        FullReads asking = new FullReads(rig.transport, rig.hub, rig.applied, rig.told, rig.sources, rig.ticker,
            TestPatience.SOCKET, again::add);
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> asking.read(av));
        rig.speaker(1).awaitRequest();

        lane(av).offer(event(0));
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(again).isEmpty();
    }

    @Test
    void theLinkReadsAgainAfterAWaitWhenAnEventOvertookTheReadOfALostSource() throws Exception {
        LinkSettings settings = new LinkSettings("", Optional.empty(), target -> Optional.empty(),
            new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), List.of(), TestTimings.normal(),
            TestPatience.SOCKET, Optional.empty());
        ManualClock clock = new ManualClock();
        ManualScheduler waits = new ManualScheduler(clock);
        LinkCore core = new LinkCore(settings, new LinkClocks(clock, clock.ticker()), waits, Runnable::run,
            SpeakerEndpointPolicy.production(), () -> null, () -> null);
        core.cache.offer(rig.cache.current().orElseThrow());
        core.health.track(av.player());
        core.health.reachable(av.player(), core.health.mark(av.player()));
        core.sources.lost(av);
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> core.reads.request(av));
        rig.speaker(1).awaitRequest();
        synchronized (core.applied.lock(av)) {
            core.applied.bump(av);
        }
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
        rig.speaker(1).answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml"));
        int before = rig.count("GetTransportInfo");

        waits.advance(TestTimings.normal().subscribeBackoffMin());

        assertThat(rig.count("GetTransportInfo")).isEqualTo(before + 1);
    }
}
