package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** A loss is a flag in the hub, never queued work, and is told before the next queued call (ADR-0045). */
class HubLossTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final LinkKey AV = new LinkKey(ONE, EventService.AV_TRANSPORT);
    private static final LinkKey RC = new LinkKey(ONE, EventService.RENDERING_CONTROL);
    private static final PlayerReport QUEUE_FILLED = new PlayerReport(null, null, null, null, null, null,
        TrackState.ABSENT, null, null, null, null, "x-fake:filled");

    /** The test's hand: nothing runs until it is told to. */
    private final Queue<Runnable> tasks = new ArrayDeque<>();
    private final Executor hand = tasks::add;
    private final List<String> heard = new ArrayList<>();
    private final ListenerHub hub = new ListenerHub(hand, 4);
    private final Sources sources = new Sources(hub, new TopologyCache(topology -> { }));
    private Runnable whileTellingLosses = () -> { };

    HubLossTest() {
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
                heard.add("topology");
            }

            @Override
            public void lost(Losses losses) {
                heard.add("lost " + losses.players().size() + (losses.topology() ? " topology" : "")
                    + (losses.favourites() ? " favourites" : ""));
                whileTellingLosses.run();
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
                heard.add("report");
            }

            @Override
            public void oldPlayerReport(PlayerId player, PlayerReport report) {
                heard.add("old report");
            }

            @Override
            public void playerRead(PlayerId player, EventService service, PlayerReport report) {
                heard.add("whole " + service);
            }

            @Override
            public void topologyLost(long readSeq) {
                heard.add("topology counts from " + readSeq);
            }

            @Override
            public void householdChanged() {
                heard.add("household");
            }
        });
    }

    private void run() {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    @Test
    void aFloodOfDroppedCallsAddsNoWorkAndTheLossIsToldOnceAheadOfTheNextReport() {
        AtomicInteger resyncs = new AtomicInteger();
        hub.onOverflow(() -> sources.lostAll(List.of(ONE, TWO)), resyncs::incrementAndGet);
        for (int i = 0; i < 4; i++) {
            hub.householdChanged();
        }

        for (int i = 0; i < 5_000; i++) {
            hub.householdChanged();
        }

        assertThat(tasks).as("one drain and one resynchronisation, however many were dropped").hasSize(2);
        run();
        assertThat(heard).containsExactly("lost 4 topology favourites", "household", "household", "household",
            "household");
        assertThat(resyncs).hasValue(1);

        heard.clear();
        for (PlayerId player : List.of(ONE, TWO)) {
            for (EventService service : new EventService[] {EventService.AV_TRANSPORT,
                EventService.RENDERING_CONTROL}) {
                LinkKey key = new LinkKey(player, service);
                assertThat(sources.restore(key, sources.losses(key), PlayerReport.empty())).isTrue();
                assertThat(sources.unheard(key)).isFalse();
            }
        }
        run();
        assertThat(heard).containsExactly("whole AV_TRANSPORT", "whole RENDERING_CONTROL", "whole AV_TRANSPORT",
            "whole RENDERING_CONTROL");
    }

    @Test
    void aLossWakesAnIdleHub() {
        sources.lost(AV);

        assertThat(tasks).hasSize(1);
        run();
        assertThat(heard).containsExactly("lost 1");
    }

    @Test
    void aLossFoundWhileTheLossesAreBeingToldIsToldTooBeforeTheNextCall() {
        whileTellingLosses = () -> {
            whileTellingLosses = () -> { };
            sources.lost(RC);
        };
        hub.householdChanged();
        sources.lost(AV);

        run();

        assertThat(heard).containsExactly("lost 1", "lost 1", "household");
    }

    @Test
    void whatRestoresASourceAndIsStillWaitingWhenItIsLostAgainIsToldAsOldWords() {
        sources.lost(AV);
        run();
        heard.clear();
        sources.restore(AV, sources.losses(AV), PlayerReport.empty());

        sources.lost(AV);
        sources.restore(AV, sources.losses(AV), PlayerReport.empty());
        run();

        assertThat(heard).containsExactly("lost 1", "old report", "whole AV_TRANSPORT");
    }

    @Test
    void whatWasSaidBeforeALossIsToldAsOldWordsWithNoLossOfItsOwn() {
        hub.playerReport(ONE, QUEUE_FILLED);
        run();
        assertThat(heard).containsExactly("report");
        heard.clear();

        long arrived = sources.losses(AV);
        hub.playerReport(ONE, QUEUE_FILLED, () -> sources.losses(AV) == arrived);
        sources.lost(AV);
        run();

        assertThat(heard).containsExactly("lost 1", "old report");
    }

    @Test
    void theSameWhenItWasQueuedAsTheWholeWordOfItsSource() {
        sources.lost(AV);
        run();
        heard.clear();
        sources.restore(AV, sources.losses(AV), QUEUE_FILLED);

        sources.lost(AV);
        run();

        assertThat(heard).containsExactly("lost 1", "old report");
    }

    @Test
    void aTopologyReadThatIsStillWaitingWhenTheTopologyIsLostRestoresNothing() {
        LinkKey topology = new LinkKey(ONE, EventService.ZONE_GROUP_TOPOLOGY);
        sources.topologyRead(topology, sources.losses(topology), 7);

        sources.lost(topology);
        run();

        assertThat(heard).containsExactly("lost 0 topology");
    }

    @Test
    void aPlayerThatIsNoLongerTheAnchorSaysNothingOfTheHouseholdOnceTheAnchorTellsIt() {
        sources.anchor(() -> Optional.of(TWO));
        sources.liveness(key -> true);
        for (EventService service : new EventService[] {EventService.ZONE_GROUP_TOPOLOGY,
            EventService.CONTENT_DIRECTORY}) {
            sources.lost(new LinkKey(ONE, service));
            sources.lostIfHeard(new LinkKey(ONE, service));
        }
        assertThat(tasks).as("the anchor's subscription still tells").isEmpty();

        sources.liveness(key -> !key.player().equals(TWO));
        sources.lost(new LinkKey(ONE, EventService.CONTENT_DIRECTORY));
        run();

        assertThat(heard).as("until the new anchor is heard, the old one's loss counts")
            .containsExactly("lost 0 favourites");
    }

    @Test
    void withNoPlayerToAskTheTopologyOfEverySourceIsStillLost() {
        hub.onOverflow(() -> sources.lostAll(Set.of()), () -> { });
        for (int i = 0; i < 5; i++) {
            hub.householdChanged();
        }

        run();

        assertThat(heard).startsWith("lost 0 topology favourites");
    }

    @Test
    void aFormerAnchorsLossCountedAfterTheNewOneWasReadAsksTheNewOneAgain() {
        LinkKey old = new LinkKey(ONE, EventService.ZONE_GROUP_TOPOLOGY);
        LinkKey now = new LinkKey(TWO, EventService.ZONE_GROUP_TOPOLOGY);
        List<LinkKey> asked = new ArrayList<>();
        AtomicBoolean granted = new AtomicBoolean();
        sources.anchor(() -> Optional.of(TWO));
        sources.asks(asked::add);
        sources.liveness(key -> {
            if (granted.getAndSet(true)) {
                return true;
            }
            // as it answers, the new anchor is granted and read
            sources.topologyRead(now, sources.losses(now), 7);
            return false;
        });

        sources.lost(old);

        assertThat(sources.unheard(now)).isTrue();
        assertThat(asked).containsExactly(now);
    }

    @Test
    void theAnchorsOwnLossAndAPlayersAskNothingMore() {
        List<LinkKey> asked = new ArrayList<>();
        sources.anchor(() -> Optional.of(TWO));
        sources.asks(asked::add);

        sources.lost(new LinkKey(TWO, EventService.ZONE_GROUP_TOPOLOGY));
        sources.lost(AV);

        assertThat(sources.unheard(AV)).as("a player's own loss counts, whoever the anchor is").isTrue();
        assertThat(asked).isEmpty();
    }

    @Test
    void aLossOfTheFavouritesAloneOrOfTheGroupingAloneIsTold() {
        hub.lost(new Losses(Set.of(), false, true));
        run();
        hub.lost(new Losses(Set.of(), true, false));
        run();

        assertThat(heard).containsExactly("lost 0 favourites", "lost 0 topology");
    }

    @Test
    void aPlainReportThatNamesNoOriginIsNotFollowedByTheLossAgain() {
        hub.playerReport(ONE, PlayerReport.empty());
        sources.lost(AV);

        run();

        assertThat(heard).containsExactly("lost 1", "report");
    }

    @Test
    void aWholeWordWithNothingToAskOfItIsHeardAsWhole() {
        hub.playerRead(ONE, EventService.AV_TRANSPORT, PlayerReport.empty());

        run();

        assertThat(heard).containsExactly("whole AV_TRANSPORT");
    }
    @Test
    void aLossWithNothingLeftToTellIsNotTold() {
        // what a second request finds when the one before it took its flags
        hub.lost(new Losses(Set.of(), false, false));

        run();

        assertThat(heard).isEmpty();
    }

    @Test
    void withEventingAPlayerGoingSilentTakesNothingOfTheHouseholdEvenAsTheLast() {
        sources.liveness(key -> true);

        sources.silenced(List.of(ONE), true);
        run();

        assertThat(heard).containsExactly("lost 2");
    }

    private void runAll() {
        while (!tasks.isEmpty()) {
            tasks.remove().run();
        }
    }

    @Test
    void aLossIsUntoldFromItsFlagUntilEveryListenerHasReturned() {
        List<Boolean> during = new ArrayList<>();
        whileTellingLosses = () -> during.add(hub.untold(AV) && hub.untold(EventService.CONTENT_DIRECTORY));

        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void lossesTakenIn() {
                during.add(!hub.untold(AV));
            }
        });

        hub.lost(new Losses(Set.of(new Losses.Source(ONE, EventService.AV_TRANSPORT)), false, true));

        assertThat(hub.untold(AV)).isTrue();
        assertThat(hub.untold(RC)).isFalse();
        assertThat(hub.untold(EventService.ZONE_GROUP_TOPOLOGY)).isFalse();
        runAll();
        assertThat(during).as("while told, and then that it has been").containsExactly(true, true);
        assertThat(hub.untold(AV)).isFalse();
        assertThat(hub.untold(EventService.CONTENT_DIRECTORY)).isFalse();
    }

    @Test
    void aSourceLostAgainWhileItsLossIsToldStaysUntoldUntilThatIsToldToo() {
        List<Boolean> during = new ArrayList<>();
        whileTellingLosses = () -> {
            during.add(hub.untold(EventService.ZONE_GROUP_TOPOLOGY));
            if (during.size() == 1) {
                hub.topologyLost(Long.MAX_VALUE);
            }
        };

        hub.topologyLost(Long.MAX_VALUE);
        runAll();

        assertThat(during).containsExactly(true, true);
        assertThat(hub.untold(EventService.ZONE_GROUP_TOPOLOGY)).isFalse();
    }

    @Test
    void aListenerThatThrowsLeavesNothingUntold() {
        whileTellingLosses = () -> {
            throw new IllegalStateException("invented");
        };

        hub.sourceLost(ONE, EventService.RENDERING_CONTROL);
        runAll();

        assertThat(hub.untold(RC)).isFalse();
    }
}
