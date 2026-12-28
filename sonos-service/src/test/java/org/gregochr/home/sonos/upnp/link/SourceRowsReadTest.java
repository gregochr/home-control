package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
            TestPatience.SOCKET);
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

        assertThat(rig.heard.marks).isEmpty();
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
}
