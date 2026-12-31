package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.gregochr.home.sonos.upnp.LastChangeParser;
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
            TestPatience.SOCKET, LinkRig.atOnce(key -> { }));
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

        rig.sources.silenced(List.of(rig.player(1)), false);
        gate.countDown();
        running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL");
        assertThat(rig.heard.reports).as("the late answer was taken, and said as values only").hasSize(1);
    }

    @Test
    void restoredByTheFirstEventOfASubscriptionAndNotByAnOrdinaryOne() {
        Lane lane = lane(av);

        lane.offer(lane.stamped(event(0)));
        lane.offer(lane.stamped(event(1)));

        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT");
        assertThat(rig.heard.reports).hasSize(2);
    }

    @Test
    void lostByASequenceGapButNotByADuplicateOrAnOldOne() {
        Lane lane = lane(av);
        lane.offer(lane.stamped(event(0)));
        lane.offer(lane.stamped(event(1)));
        lane.offer(lane.stamped(event(1)));
        lane.offer(lane.stamped(event(0)));
        assertThat(rig.heard.marks).containsExactly("read AV_TRANSPORT");

        lane.offer(lane.stamped(event(3)));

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
        lane.offer(lane.stamped(event(0)));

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
            TestPatience.SOCKET, LinkRig.atOnce(again::add));
        Lane lane = lane(av);
        lane.offer(lane.stamped(event(0)));
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        rig.sources.lost(av);
        rig.heard.marks.clear();
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> asking.read(av));
        rig.speaker(1).awaitRequest();

        lane.offer(lane.stamped(event(1)));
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
        assertThat(rig.heard.lostAt).as("the read under way does not count").containsExactly(Long.MAX_VALUE);
        long underWay = rig.cache.current().orElseThrow().readSeq();

        reads.read(topology);

        assertThat(rig.heard.lostAt).hasSize(2);
        assertThat(rig.heard.lostAt.get(1)).isGreaterThan(underWay)
            .isLessThanOrEqualTo(rig.cache.current().orElseThrow().readSeq());
    }

    @Test
    void changesDroppedBeforeTheListenersHeardThemLoseEverySource() {
        rig.sources.lostAll(rig.cache.current().orElseThrow().players().stream().map(Player::id).toList());

        assertThat(rig.heard.marks).containsExactly("lost AV_TRANSPORT", "lost RENDERING_CONTROL",
            "lost AV_TRANSPORT", "lost RENDERING_CONTROL", "lost topology", "lost favourites");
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

        assertThat(rig.count("GetZoneGroupState")).as("the grouping was read").isEqualTo(1);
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
            TestPatience.SOCKET, LinkRig.atOnce(again::add));
        CountDownLatch gate = rig.speaker(1).gate();
        rig.speaker(1).always("GetTransportInfo",
            new Held(gate, new Answer(200, Fixtures.text("soap/transport-info.xml"), Map.of())));
        CompletableFuture<Void> running = CompletableFuture.runAsync(() -> asking.read(av));
        rig.speaker(1).awaitRequest();

        lane(av).offer(lane(av).stamped(event(0)));
        try (LogCapture log = new LogCapture(FullReads.class)) {
            gate.countDown();
            running.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

            assertThat(log.everything()).as("the late answer was taken, and discarded")
                .anyMatch(line -> line.contains("discarded"));
        }
        assertThat(again).isEmpty();
    }

    @Test
    void theTopologyIsNotRestoredOnceNobodyIsLeftThoughItsSubscriptionIsStillLive() {
        // the subscription is dropped only when the listeners hear of the last player going, after health knows
        rig.sources.liveness(key -> true);
        rig.sources.readsFrom(() -> false, player -> false);

        reads.read(new LinkKey(rig.player(1), EventService.ZONE_GROUP_TOPOLOGY));

        assertThat(rig.count("GetZoneGroupState")).as("the grouping was read").isEqualTo(1);
        assertThat(rig.heard.lostAt).isEmpty();
    }
}
