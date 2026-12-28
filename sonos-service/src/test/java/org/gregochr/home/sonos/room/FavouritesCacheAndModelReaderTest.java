package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Function;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** The two background readers, on an executor the test runs by hand and manual time. */
class FavouritesCacheAndModelReaderTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    /** Keeps what it is given until the test runs it. */
    private static final class HandExecutor implements Executor {

        private final Deque<Runnable> tasks = new ArrayDeque<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        int waiting() {
            return tasks.size();
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.poll().run();
            }
        }
    }

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final HandExecutor executor = new HandExecutor();
    private final List<Deadline> deadlines = new ArrayList<>();
    private final List<List<Favourite>> loaded = new ArrayList<>();
    private CallResult<List<Favourite>> answer = new CallResult.Ok<>(List.of(new Favourite("FV:1", "Jazz",
        FavouriteType.INSTANT_PLAY, "uri", "<DIDL/>", "object.container")));

    private Error sinkFailure;

    private FavouritesCache cache() {
        Function<Deadline, CallResult<List<Favourite>>> source = deadline -> {
            deadlines.add(deadline);
            return answer;
        };
        return new FavouritesCache(executor, source, clock.ticker(), TIMEOUT, list -> {
            if (sinkFailure != null) {
                throw sinkFailure;
            }
            loaded.add(list);
        });
    }

    @Test
    void theFirstTopologyStartsARead() {
        FavouritesCache cache = cache();

        cache.topologyChanged(Topologies.of(1, 1));
        cache.topologyChanged(Topologies.of(2, 1));
        executor.runAll();

        assertThat(loaded).hasSize(1);
        assertThat(deadlines).hasSize(1);
        assertThat(deadlines.get(0).remaining()).isEqualTo(TIMEOUT);
    }

    @Test
    void aBurstOfRequestsCausesAtMostTwoReads() {
        FavouritesCache cache = cache();

        for (int i = 0; i < 50; i++) {
            cache.favouritesChanged();
        }
        assertThat(executor.waiting()).isEqualTo(1);
        executor.runAll();

        assertThat(deadlines).hasSize(2);
        cache.request();
        executor.runAll();
        assertThat(deadlines).hasSize(3);
    }

    @Test
    void theSlowPollAsksAgainAndStopEndsIt() {
        FavouritesCache cache = cache();
        cache.start(scheduler, Duration.ofMinutes(10));

        scheduler.advance(Duration.ofMinutes(10));
        executor.runAll();
        assertThat(loaded).hasSize(1);

        scheduler.advance(Duration.ofMinutes(10));
        executor.runAll();
        assertThat(loaded).hasSize(2);

        cache.stop();
        scheduler.advance(Duration.ofMinutes(30));
        executor.runAll();
        assertThat(loaded).hasSize(2);
    }

    @Test
    void stoppingACacheThatWasNeverStartedIsHarmless() {
        cache().stop();

        executor.runAll();
        assertThat(loaded).as("a cache that never started loads nothing").isEmpty();
        assertThat(scheduler.pendingTasks()).as("and has nothing scheduled").isZero();
    }

    @Test
    void aFailedReadGivesNothingToTheSinkAndTheNextOneStillRuns() {
        FavouritesCache cache = cache();
        answer = new CallResult.Unreachable<>(Reason.NO_ROUTE, Step.BROWSE);

        cache.request();
        executor.runAll();
        assertThat(loaded).isEmpty();

        answer = new CallResult.Ok<>(List.of());
        cache.request();
        executor.runAll();
        assertThat(loaded).hasSize(1);
    }

    @Test
    void aReadThatThrowsDoesNotStopTheNextOneAndAPendingRequestStillRuns() {
        FavouritesCache cache = cache();
        answer = null;

        cache.request();
        cache.request();
        executor.runAll();

        assertThat(deadlines).hasSize(2);
        answer = new CallResult.Ok<>(List.of());
        cache.request();
        executor.runAll();
        assertThat(loaded).hasSize(1);
    }

    @Test
    void aReadThatFailsWithAnErrorStillFreesTheCache() {
        FavouritesCache cache = cache();
        sinkFailure = new AssertionError("boom");

        cache.request();
        assertThatThrownBy(executor::runAll).isInstanceOf(AssertionError.class);

        sinkFailure = null;
        cache.request();
        executor.runAll();
        assertThat(loaded).hasSize(1);
    }

    @Test
    void anExecutorThatRefusesTheReadLeavesTheCacheFreeToTryAgain() {
        List<Runnable> refused = new ArrayList<>();
        FavouritesCache cache = new FavouritesCache(task -> {
            refused.add(task);
            throw new RejectedExecutionException("full");
        }, deadline -> answer, clock.ticker(), TIMEOUT, loaded::add);

        cache.request();
        cache.request();

        assertThat(refused).hasSize(2);
    }

    @Test
    void theOtherEventsAreNotAboutFavourites() {
        FavouritesCache cache = cache();

        cache.playerReport(FakeIds.player(1), PlayerReport.empty());
        cache.statusChanged(FakeIds.player(1));
        cache.householdChanged();
        cache.sourceLost(FakeIds.player(1), EventService.AV_TRANSPORT);

        assertThat(executor.waiting()).isZero();
    }

    @Test
    void eachPlayersModelIsReadOnceAndAFailureIsRetriedOnTheNextTopology() {
        List<PlayerId> asked = new ArrayList<>();
        Map<PlayerId, CallResult<String>> answers = new HashMap<>();
        answers.put(FakeIds.player(1), new CallResult.Ok<>("One"));
        answers.put(FakeIds.player(2), new CallResult.Unreachable<>(Reason.NO_ROUTE, Step.DEVICE_DESCRIPTION));
        answers.put(FakeIds.player(3), new CallResult.Ok<>(null));
        Map<PlayerId, String> models = new HashMap<>();
        ModelReader reader = new ModelReader(executor, (player, deadline) -> {
            asked.add(player);
            return answers.get(player);
        }, clock.ticker(), TIMEOUT, models::put);

        reader.topologyChanged(Topologies.of(1, 1, 2, 3));
        executor.runAll();

        assertThat(asked).containsExactly(FakeIds.player(1), FakeIds.player(2), FakeIds.player(3));
        assertThat(models).containsExactly(Map.entry(FakeIds.player(1), "One"));

        answers.put(FakeIds.player(2), new CallResult.Ok<>("Five"));
        asked.clear();
        reader.topologyChanged(Topologies.of(2, 1, 2, 3));
        executor.runAll();

        assertThat(asked).containsExactly(FakeIds.player(2), FakeIds.player(3));
        assertThat(models).containsEntry(FakeIds.player(2), "Five");
    }

    @Test
    void theOtherEventsAreNotAboutModels() {
        ModelReader reader = new ModelReader(executor, (player, deadline) -> new CallResult.Ok<>("x"),
            clock.ticker(), TIMEOUT, (player, model) -> { });

        reader.playerReport(FakeIds.player(1), PlayerReport.empty());
        reader.favouritesChanged();
        reader.statusChanged(FakeIds.player(1));
        reader.householdChanged();

        assertThat(executor.waiting()).isZero();
    }

    @Test
    void aListReadUnderWayWhenAChangeWasMissedIsDroppedForTheOneThatFollows() {
        List<List<Favourite>> passed = new ArrayList<>();
        AtomicReference<FavouritesCache> cache = new AtomicReference<>();
        AtomicInteger reads = new AtomicInteger();
        cache.set(new FavouritesCache(Runnable::run, deadline -> {
            if (reads.incrementAndGet() == 1) {
                cache.get().favouritesLost();
            }
            return new CallResult.Ok<>(List.of());
        }, System::nanoTime, Duration.ofSeconds(1), passed::add));

        cache.get().request();

        assertThat(reads).hasValue(2);
        assertThat(passed).hasSize(1);
    }
}
