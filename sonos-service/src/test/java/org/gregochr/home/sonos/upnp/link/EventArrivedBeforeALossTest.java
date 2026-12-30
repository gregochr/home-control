package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.Queue;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a queue was filled from only an event says, so an event that arrived before a loss never says it after that
 * loss, however late it is applied or told (ADR-0045).
 */
class EventArrivedBeforeALossTest {

    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final ListenerHub hub = new ListenerHub(tasks::add);
    private final Sources sources = new Sources(hub, new TopologyCache(hub::topologyChanged));
    private final LinkKey av = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private final EventProcessor processor = new EventProcessor(new LastChangeParser(new TransportStates()), hub,
        new AppliedCounters(), new LastTold(), sources, key -> { });
    private final Lane.Sink sink = processor.sinkFor(av);
    /** As the rooms keep it: an event that names the source says it, and a loss unsays it. */
    private boolean originHeard;

    EventArrivedBeforeALossTest() {
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
                originHeard |= report.enqueuedUri() != null;
            }

            @Override
            public void sourceLost(PlayerId player, EventService service) {
                originHeard &= service != EventService.AV_TRANSPORT;
            }
        });
    }

    private Lane.Event arrives(long seq) {
        return sink.received(new Lane.Event("uuid:FAKE-SID-1", seq, LossSpeaker.playingFrom("x-fake:station")));
    }

    private void told() {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    @Test
    void anOrdinaryEventAfterALossSaysWhereTheQueueCameFrom() {
        sources.lost(av);
        sink.apply(arrives(1));
        told();

        assertThat(originHeard).isTrue();
    }

    @Test
    void theFirstEventAfterALossSaysWhereTheQueueCameFrom() {
        sources.lost(av);
        sink.apply(arrives(0));
        told();

        assertThat(originHeard).isTrue();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void aLossBetweenArrivalAndApplyLeavesItUnheard(long seq) {
        Lane.Event event = arrives(seq);
        sources.lost(av);
        sink.apply(event);
        told();

        assertThat(originHeard).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void aLossBetweenApplyAndTellingLeavesItUnheard(long seq) {
        sink.apply(arrives(seq));
        sources.lost(av);
        told();

        assertThat(originHeard).isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void aLossAfterTellingUnsaysIt(long seq) {
        sink.apply(arrives(seq));
        told();
        assertThat(originHeard).isTrue();

        sources.lost(av);
        told();

        assertThat(originHeard).isFalse();
    }
}
