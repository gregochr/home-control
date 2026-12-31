package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a queue was filled from only an event says, so an event that arrived before a loss never says it after that
 * loss, however late it is applied or told (ADR-0045).
 */
class EventArrivedBeforeALossTest {

    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final List<LinkKey> asked = new ArrayList<>();
    private final LinkKey av = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private ListenerHub hub;
    private Sources sources;
    private Lane.Sink sink;
    /** As the rooms keep it: an event that names the source says it, and a loss unsays it. */
    private boolean originHeard;
    /** What the listeners have as lost. */
    private final Set<EventService> lost = EnumSet.noneOf(EventService.class);
    /** Whether old words were ever told of a source the listeners did not have as lost: they would stand by them. */
    private boolean oldStoodBy;

    @BeforeEach
    void theHubTellsWhenRun() {
        hubTells(tasks::add);
    }

    /** Builds the link on a hub that tells on this executor. */
    private void hubTells(Executor backing) {
        hub = new ListenerHub(backing);
        sources = new Sources(hub, new TopologyCache(hub::topologyChanged));
        sink = new EventProcessor(new LastChangeParser(new TransportStates()), hub, new AppliedCounters(),
            new LastTold(), sources, asked::add).sinkFor(av);
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
                originHeard |= report.enqueuedUri() != null;
            }

            @Override
            public void oldPlayerReport(PlayerId player, PlayerReport report) {
                // its words are old: they say nothing of where a queue was filled from
                oldStoodBy |= !lost.contains(EventService.AV_TRANSPORT);
            }

            @Override
            public void sourceLost(PlayerId player, EventService service) {
                originHeard &= service != EventService.AV_TRANSPORT;
                lost.add(service);
            }

            @Override
            public void playerRead(PlayerId player, EventService service, PlayerReport report) {
                lost.remove(service);
                playerReport(player, report);
            }
        });
    }

    private Lane.Event arrives(long seq) {
        return new Lane.Event("uuid:FAKE-SID-1", seq, LossSpeaker.playingFrom("x-fake:station"), sink.losses());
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

    @ParameterizedTest
    @ValueSource(longs = {0, 1})
    void anOldEventAppliedAfterAReadRestoredTheSourceIsALossAndIsReadAfreshAtOnce(long seq) {
        Lane.Event event = arrives(seq);
        sources.lost(av);
        sources.restore(av, sources.losses(av), PlayerReport.empty());
        told();

        sink.apply(event);
        told();

        assertThat(sources.unheard(av)).as("its old words are over the read's").isTrue();
        assertThat(asked).containsExactly(av);
        assertThat(lost).containsExactly(EventService.AV_TRANSPORT);

        sources.restore(av, sources.losses(av), PlayerReport.empty());
        told();
        assertThat(lost).isEmpty();
    }

    /**
     * Every order in which an event can arrive and be applied among a loss, a read that restores and the tellings,
     * with a hub that tells when its turn comes and with one that keeps up and tells at once.
     */
    static Stream<Arguments> orders() {
        return Stream.of(false, true).flatMap(atOnce -> Stream.of(0L, 1L).flatMap(seq -> permutations("APLRT")
            .filter(order -> order.indexOf('A') < order.indexOf('P'))
            .map(order -> Arguments.of(atOnce, seq, order))));
    }

    private static Stream<String> permutations(String steps) {
        if (steps.isEmpty()) {
            return Stream.of("");
        }
        return IntStream.range(0, steps.length()).boxed().flatMap(at -> permutations(steps.substring(0, at)
            + steps.substring(at + 1)).map(rest -> steps.charAt(at) + rest));
    }

    @ParameterizedTest
    @MethodSource("orders")
    void whateverTheListenersHaveAsLostSourcesHasAsUnheard(boolean atOnce, long seq, String order) {
        if (atOnce) {
            hubTells(Runnable::run);
        }
        Lane.Event event = null;
        for (char step : order.toCharArray()) {
            switch (step) {
                case 'A' -> event = arrives(seq);
                case 'P' -> sink.apply(event);
                case 'L' -> sources.lost(av);
                case 'R' -> sources.restore(av, sources.losses(av), PlayerReport.empty());
                default -> told();
            }
        }
        told();

        assertThat(lost.contains(EventService.AV_TRANSPORT)).isEqualTo(sources.unheard(av));
        assertThat(originHeard).as("only an event that arrived after the loss says it")
            .isEqualTo(order.indexOf('L') < order.indexOf('A'));
        assertThat(oldStoodBy).as("old words are never told of a source not yet said to be lost").isFalse();
    }
}
