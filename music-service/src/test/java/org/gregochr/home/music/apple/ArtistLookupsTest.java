package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.Test;

class ArtistLookupsTest {

    /** No jitter: the middle of the range. */
    private static final RandomGenerator STEADY = new RandomGenerator() {
        @Override
        public long nextLong() {
            return 0;
        }

        @Override
        public double nextDouble() {
            return 0.5;
        }
    };

    private final ManualScheduler scheduler = new ManualScheduler();
    private final StubApple apple = new StubApple();
    private final CallGate gate = new CallGate(scheduler.clock().ticker(), new AdvancingWaiter(scheduler.clock()));
    private final AtomicInteger told = new AtomicInteger();
    private final ArtistLookups lookups = lookups(Runnable::run);

    private ArtistLookups lookups(Executor worker) {
        return new ArtistLookups(new AppleApi(apple, "gb"), gate, scheduler, scheduler.clock().ticker(), worker,
            STEADY);
    }

    private static MusicItem album(int id) {
        return new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, Integer.toString(id));
    }

    /** Apple knows every album asked for, by an artist named for the number and the suffix. */
    private void knowsEverything(String suffix) {
        apple.answer(uri -> {
            String ids = uri.getQuery().substring("id=".length(), uri.getQuery().indexOf('&'));
            return StubApple.results(java.util.Arrays.stream(ids.split(","))
                .map(id -> StubApple.album(Long.parseLong(id), "n", "artist" + id + suffix))
                .toArray(String[]::new));
        });
    }

    private void advance(Duration amount) {
        scheduler.advance(amount);
        assertThat(scheduler.failures()).isEmpty();
    }

    private List<String> askedIds() {
        return apple.asked.stream().map(uri -> uri.getQuery().substring("id=".length(), uri.getQuery().indexOf('&')))
            .toList();
    }

    private static String ids(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(Integer::toString).collect(Collectors.joining(","));
    }

    @Test
    void nothingIsAskedUntilItHasStarted() {
        knowsEverything("");
        lookups.wanted(List.of(album(1)));
        advance(Duration.ofDays(2));
        assertThat(apple.asked).isEmpty();

        lookups.start(told::incrementAndGet);
        advance(Duration.ZERO);

        assertThat(lookups.artist(album(1)).value()).isEqualTo("artist1");
        assertThat(told).hasValue(1);
    }

    @Test
    void onlyAlbumsAndTracksAreAskedForManyAtATime() {
        knowsEverything("");
        lookups.start(told::incrementAndGet);
        List<MusicItem> items = new ArrayList<>(IntStream.rangeClosed(1, 120).mapToObj(ArtistLookupsTest::album)
            .toList());
        items.add(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.TRACK, "500"));
        items.add(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, "pl.abc"));
        items.add(new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, "global_svc_1"));

        lookups.wanted(items);
        advance(Duration.ZERO);

        assertThat(askedIds()).containsExactly(ids(1, 50), ids(51, 100), ids(101, 120) + ",500");
        assertThat(lookups.artist(album(120)).value()).isEqualTo("artist120");
    }

    @Test
    void aNameIsAskedForAgainAfterADayAndNotBefore() {
        knowsEverything("");
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);
        knowsEverything("-new");

        advance(Duration.ofDays(1).minusNanos(1));
        assertThat(apple.asked).hasSize(1);
        advance(Duration.ofNanos(1));

        assertThat(apple.asked).hasSize(2);
        assertThat(lookups.artist(album(1)).value()).isEqualTo("artist1-new");
        assertThat(told).hasValue(2);
    }

    @Test
    void aListAskedForAgainWithNothingNewAsksNothing() {
        knowsEverything("");
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1), album(2)));
        advance(Duration.ZERO);

        lookups.wanted(List.of(album(2), album(1)));
        lookups.wanted(List.of(album(2)));
        advance(Duration.ofHours(1));

        assertThat(apple.asked).hasSize(1);
        assertThat(lookups.artist(album(1))).as("forgotten with its entry").isEqualTo(Known.unknown());
    }

    @Test
    void whileAppleDoesNotAnswerItTriesLessAndLessOften() {
        apple.answer(new Exchange.TimedOut());
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);

        advance(Duration.ofSeconds(30).minusNanos(1));
        assertThat(apple.asked).hasSize(1);
        advance(Duration.ofNanos(1));
        assertThat(apple.asked).hasSize(2);
        advance(Duration.ofSeconds(60).minusNanos(1));
        assertThat(apple.asked).hasSize(2);
        // A new item waits for the retry rather than asking at once.
        lookups.wanted(List.of(album(1), album(2)));
        advance(Duration.ZERO);
        assertThat(apple.asked).hasSize(2);
        knowsEverything("");
        advance(Duration.ofNanos(1));

        assertThat(askedIds()).containsExactly("1", "1", "1,2");
        assertThat(lookups.artist(album(2)).value()).isEqualTo("artist2");
        assertThat(told).hasValue(1);
        // And a success starts the delays over.
        apple.answer(new Exchange.TimedOut());
        lookups.wanted(List.of(album(1), album(2), album(3)));
        advance(Duration.ZERO);
        advance(Duration.ofSeconds(30));
        assertThat(apple.asked).hasSize(5);
    }

    @Test
    void aFailureWithNothingLeftToRetryDoesNotHoldBackTheNextNewItem() {
        apple.answer(new Exchange.TimedOut());
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);
        lookups.wanted(List.of());
        advance(Duration.ofHours(1));
        knowsEverything("");

        lookups.wanted(List.of(album(2)));
        advance(Duration.ZERO);

        assertThat(askedIds()).containsExactly("1", "2");
    }

    @Test
    void aNameOnceKnownStaysWhenAppleStopsKnowingItOrAnswering() {
        knowsEverything("");
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);

        apple.answer(StubApple.results());
        advance(Duration.ofDays(1));
        assertThat(lookups.artist(album(1)).value()).isEqualTo("artist1");
        apple.answer(StubApple.body(503, ""));
        advance(Duration.ofDays(1));

        assertThat(lookups.artist(album(1)).value()).isEqualTo("artist1");
        assertThat(told).hasValue(1);
    }

    @Test
    void anIdAppleDoesNotKnowIsNotAskedAboutAgainForADay() {
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        advance(Duration.ofHours(23));

        assertThat(apple.asked).hasSize(1);
        assertThat(lookups.artist(album(1))).isEqualTo(Known.of(null));
        assertThat(told).as("no longer unknown, though there is no name").hasValue(1);
    }

    @Test
    void theLookupsHaveFiveCallsAMinuteAndTheRestWait() {
        knowsEverything("");
        lookups.start(told::incrementAndGet);
        lookups.wanted(IntStream.rangeClosed(1, 300).mapToObj(ArtistLookupsTest::album).toList());
        advance(Duration.ZERO);
        assertThat(apple.asked).hasSize(5);

        advance(Duration.ofMinutes(1).minusNanos(1));
        assertThat(apple.asked).hasSize(5);
        advance(Duration.ofNanos(1));

        assertThat(apple.asked).hasSize(6);
        assertThat(lookups.artist(album(300)).value()).isEqualTo("artist300");
    }

    @Test
    void aLookupWaitsForASearchThatHasTheTurn() throws Exception {
        knowsEverything("");
        gate.acquire(CallGate.Use.SEARCH, Deadline.after(scheduler.clock().ticker(), Duration.ofSeconds(2)));
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);
        assertThat(apple.asked).isEmpty();

        gate.release();
        advance(Duration.ofSeconds(1).minusNanos(1));
        assertThat(apple.asked).as("it looks again a second later, not at once").isEmpty();
        advance(Duration.ofNanos(1));

        assertThat(apple.asked).hasSize(1);
    }

    @Test
    void aListenerThatFailsIsToldAgain() {
        knowsEverything("");
        AtomicInteger calls = new AtomicInteger();
        lookups.start(() -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("not now");
            }
        });
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);

        advance(Duration.ofSeconds(30));
        advance(Duration.ofHours(1));

        assertThat(calls).hasValue(2);
        assertThat(apple.asked).hasSize(1);
    }

    @Test
    void anItemAddedWhileALookIsEndingIsNotMissed() {
        knowsEverything("");
        // The first telling fails, so the retry has nothing to ask for and decides to wait a day. The list gains an
        // item as it tells, after that look chose.
        lookups.start(() -> {
            if (told.incrementAndGet() == 1) {
                throw new IllegalStateException("not now");
            }
            lookups.wanted(List.of(album(1), album(2)));
        });
        lookups.wanted(List.of(album(1)));
        advance(Duration.ZERO);

        advance(Duration.ofSeconds(30));

        assertThat(askedIds()).containsExactly("1", "2");
    }

    @Test
    void anItemAddedWhileACallThatThenFailsIsLeftForTheRetry() {
        apple.answer(uri -> {
            lookups.wanted(List.of(album(1), album(2)));
            return new Exchange.TimedOut();
        });
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));

        advance(Duration.ofSeconds(30).minusNanos(1));
        assertThat(apple.asked).hasSize(1);
        advance(Duration.ofNanos(1));

        assertThat(askedIds()).containsExactly("1", "1,2");
    }

    @Test
    void aNameForAnItemTakenOutWhileItWasAskedIsNotKept() {
        apple.answer(uri -> {
            lookups.wanted(List.of());
            return StubApple.results(StubApple.album(1, "n", "Ann"));
        });
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));

        advance(Duration.ZERO);

        assertThat(lookups.artist(album(1))).isEqualTo(Known.unknown());
        assertThat(told).hasValue(0);
    }

    @Test
    void aNameThatArrivesAsItStopsIsNotTold() {
        apple.answer(uri -> {
            lookups.stop();
            return StubApple.results(StubApple.album(1, "n", "Ann"));
        });
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));

        advance(Duration.ZERO);

        // This test's thread did the looking, so stop() interrupted it.
        assertThat(Thread.interrupted()).isTrue();
        assertThat(told).hasValue(0);
    }

    @Test
    void aLookThatCouldNotBeCancelledDoesNothingAfterStoppingOrBesideAnother() {
        List<Runnable> looks = new ArrayList<>();
        List<Runnable> work = new ArrayList<>();
        Scheduler keeping = new Scheduler() {
            @Override
            public ScheduledHandle schedule(Runnable task, Duration delay) {
                looks.add(task);
                return () -> { };
            }

            @Override
            public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                throw new UnsupportedOperationException();
            }
        };
        ArtistLookups held = new ArtistLookups(new AppleApi(apple, "gb"), gate, keeping,
            scheduler.clock().ticker(), work::add, STEADY);
        held.stop();
        held.start(told::incrementAndGet);
        assertThat(looks).isEmpty();

        ArtistLookups twice = new ArtistLookups(new AppleApi(apple, "gb"), gate, keeping,
            scheduler.clock().ticker(), work::add, STEADY);
        twice.start(told::incrementAndGet);
        looks.get(0).run();
        looks.get(0).run();
        assertThat(work).hasSize(1);
        ArtistLookups stopped = new ArtistLookups(new AppleApi(apple, "gb"), gate, keeping,
            scheduler.clock().ticker(), work::add, STEADY);
        stopped.start(told::incrementAndGet);
        stopped.stop();
        looks.get(1).run();
        assertThat(work).hasSize(1);
    }

    @Test
    void anInterruptedLookKeepsTheInterruptAndAsksNothing() {
        lookups.start(told::incrementAndGet);
        lookups.wanted(List.of(album(1)));
        Thread.currentThread().interrupt();

        advance(Duration.ZERO);

        assertThat(Thread.interrupted()).isTrue();
        assertThat(apple.asked).isEmpty();
    }

    @Test
    void stoppingInterruptsTheCallAndTellsNothingMore() throws Exception {
        knowsEverything("");
        apple.hold();
        CountDownLatch done = new CountDownLatch(1);
        ArtistLookups threaded = lookups(task -> Thread.ofVirtual().start(() -> {
            task.run();
            done.countDown();
        }));
        threaded.start(told::incrementAndGet);
        threaded.wanted(List.of(album(1)));
        advance(Duration.ZERO);
        assertThat(apple.entered.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

        threaded.stop();

        // The call is never let go: only the interrupt ends the look.
        assertThat(done.await(TestPatience.SECONDS / 2, TimeUnit.SECONDS)).isTrue();
        assertThat(told).hasValue(0);
        threaded.wanted(List.of(album(1), album(2)));
        advance(Duration.ofDays(2));
        assertThat(apple.asked).hasSize(1);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aHandOffThatIsRefusedIsTriedAgain() {
        knowsEverything("");
        AtomicInteger handOffs = new AtomicInteger();
        ArtistLookups refused = lookups(task -> {
            if (handOffs.incrementAndGet() == 1) {
                throw new RejectedExecutionException("no");
            }
            task.run();
        });
        refused.start(told::incrementAndGet);
        refused.wanted(List.of(album(1)));
        advance(Duration.ZERO);
        assertThat(apple.asked).isEmpty();

        advance(Duration.ofSeconds(30));

        assertThat(refused.artist(album(1)).value()).isEqualTo("artist1");
    }

    @Test
    void anErrorHandingOffGoesOnAndIsTriedAgain() {
        knowsEverything("");
        AtomicInteger handOffs = new AtomicInteger();
        ArtistLookups refused = lookups(task -> {
            if (handOffs.incrementAndGet() == 1) {
                throw new OutOfMemoryError("no thread");
            }
            task.run();
        });
        refused.start(told::incrementAndGet);
        refused.wanted(List.of(album(1)));

        // The scheduler keeps what a task throws.
        scheduler.advance(Duration.ZERO);
        assertThat(scheduler.failures()).singleElement().isInstanceOf(OutOfMemoryError.class);
        scheduler.advance(Duration.ofSeconds(30));

        assertThat(refused.artist(album(1)).value()).isEqualTo("artist1");
    }

    @Test
    void anItemThatHasNoArtistIsKnownToHaveNoneBeforeAnyLookUp() {
        MusicItem playlist = new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.PLAYLIST, "pl.abc");

        assertThat(lookups.artist(playlist)).isEqualTo(Known.of(null));
    }
}
