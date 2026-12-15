package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtSourceKey;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Images;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The cache and its single flight: kept answers, their times, their bounds, and followers that never pile up. */
class ArtCacheTest {

    private static final ArtSourceKey PLAYER = new ArtSourceKey.Player(FakeIds.player(1));
    private static final ArtCache.Key KEY = new ArtCache.Key(PLAYER, "id1");

    private ManualTicker ticker;
    private ExecutorService pool;

    @BeforeEach
    void start() {
        ticker = new ManualTicker();
        pool = Executors.newCachedThreadPool();
    }

    @AfterEach
    void stop() {
        pool.shutdownNow();
    }

    private static ArtLimits limits(int entries, long bytes, int waiters) {
        return new ArtLimits(Duration.ofMillis(5), TestPatience.SOCKET, 4, 1, waiters, entries, bytes,
            Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
    }

    private ArtCache cache() {
        return new ArtCache(ticker, limits(64, 16L * 1024 * 1024, 16));
    }

    private static ArtAnswer image(int padding) {
        return new ArtAnswer.Image(new ArtResult.Image(ImageType.PNG, Images.png(10, 10, padding)));
    }

    private ArtAnswer get(ArtCache cache, ArtCache.Key key, AtomicInteger loads, ArtAnswer answer) {
        return cache.get(key, _ -> {
            loads.incrementAndGet();
            return answer;
        });
    }

    @Test
    void anImageIsKeptAndTheSecondRequestIsServedWithoutALoad() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();

        ArtAnswer first = get(cache, KEY, loads, image(0));
        ArtAnswer second = get(cache, KEY, loads, ArtAnswer.NO_ART);

        assertThat(second).isSameAs(first);
        assertThat(loads).hasValue(1);
    }

    @Test
    void theSameArtIdFromAnotherSourceIsAnotherEntry() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();

        get(cache, KEY, loads, image(0));
        get(cache, new ArtCache.Key(new ArtSourceKey.Player(FakeIds.player(2)), "id1"), loads, image(0));

        assertThat(loads).hasValue(2);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void theSameArtIdFromAnOutsideHostIsAnotherEntryThanFromASpeaker() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        ArtCache.Key outside = new ArtCache.Key(new ArtSourceKey.Host(OutsideHost.parse("art.example.com")
            .orElseThrow()), "id1");

        get(cache, KEY, loads, image(0));
        get(cache, outside, loads, image(0));
        get(cache, outside, loads, image(0));

        assertThat(loads).hasValue(2);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void anImageIsKeptForTenMinutesExactly() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        get(cache, KEY, loads, image(0));

        ticker.advance(Duration.ofMinutes(10).minusNanos(1));
        get(cache, KEY, loads, image(0));
        assertThat(loads).hasValue(1);

        ticker.advance(Duration.ofNanos(1));
        get(cache, KEY, loads, image(0));
        assertThat(loads).hasValue(2);
    }

    @Test
    void aNoArtIsKeptForSixtySecondsExactly() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        get(cache, KEY, loads, ArtAnswer.NO_ART);

        ticker.advance(Duration.ofSeconds(60).minusNanos(1));
        get(cache, KEY, loads, ArtAnswer.NO_ART);
        assertThat(loads).hasValue(1);

        ticker.advance(Duration.ofNanos(1));
        get(cache, KEY, loads, ArtAnswer.NO_ART);
        assertThat(loads).hasValue(2);
    }

    @Test
    void aTimeoutIsKeptForTenSecondsExactlyAndPerKey() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        get(cache, KEY, loads, ArtAnswer.TIMED_OUT);

        ticker.advance(Duration.ofSeconds(10).minusNanos(1));
        assertThat(get(cache, KEY, loads, image(0))).isSameAs(ArtAnswer.TIMED_OUT);
        assertThat(get(cache, new ArtCache.Key(PLAYER, "other"), loads, image(0))).isInstanceOf(ArtAnswer.Image.class);
        assertThat(loads).hasValue(2);

        ticker.advance(Duration.ofNanos(1));
        assertThat(get(cache, KEY, loads, image(0))).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void theOtherAnswersAreNeverKept() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();

        for (ArtAnswer answer : List.of(ArtAnswer.BUSY, ArtAnswer.SOURCE_GONE,
            new ArtAnswer.Offline("x"))) {
            get(cache, KEY, loads, answer);
            get(cache, KEY, loads, answer);
        }

        assertThat(loads).hasValue(6);
        assertThat(cache.size()).isZero();
    }

    @Test
    void theLeastRecentlyUsedEntryGoesFirstWhenThereAreTooMany() {
        ArtCache cache = new ArtCache(ticker, limits(2, 1024 * 1024, 16));
        AtomicInteger loads = new AtomicInteger();
        ArtCache.Key a = new ArtCache.Key(PLAYER, "a");
        ArtCache.Key b = new ArtCache.Key(PLAYER, "b");
        ArtCache.Key c = new ArtCache.Key(PLAYER, "c");
        get(cache, a, loads, image(0));
        get(cache, b, loads, image(0));
        get(cache, a, loads, image(0));
        get(cache, c, loads, image(0));
        assertThat(cache.size()).isEqualTo(2);
        assertThat(loads).hasValue(3);

        get(cache, a, loads, image(0));
        assertThat(loads).as("a was used last, so it stayed").hasValue(3);
        get(cache, b, loads, image(0));
        assertThat(loads).as("b was the least recently used, so it went").hasValue(4);
    }

    @Test
    void theByteLimitEvictsAndTheTotalIsExact() {
        int size = Images.png(10, 10, 1000).length;
        ArtCache cache = new ArtCache(ticker, limits(64, 2L * size, 16));
        AtomicInteger loads = new AtomicInteger();

        get(cache, new ArtCache.Key(PLAYER, "a"), loads, image(1000));
        get(cache, new ArtCache.Key(PLAYER, "b"), loads, image(1000));
        assertThat(cache.bytes()).isEqualTo(2L * size);
        assertThat(cache.size()).isEqualTo(2);

        get(cache, new ArtCache.Key(PLAYER, "c"), loads, image(1000));
        assertThat(cache.bytes()).isEqualTo(2L * size);
        assertThat(cache.size()).isEqualTo(2);
    }

    @Test
    void anExpiredEntryGivesBackItsBytes() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        get(cache, KEY, loads, image(1000));
        long kept = cache.bytes();
        assertThat(kept).isPositive();

        ticker.advance(Duration.ofMinutes(11));
        get(cache, KEY, loads, ArtAnswer.NO_ART);

        assertThat(cache.bytes()).isZero();
    }

    @Test
    void aFollowerIsCountedWhileItWaitsTheNextOneIsBusyAndNoneIsCountedAfterwards() {
        List<Integer> countsSeen = new ArrayList<>();
        List<ArtAnswer> nested = new ArrayList<>();
        AtomicBoolean armed = new AtomicBoolean();
        AtomicBoolean asked = new AtomicBoolean();
        AtomicReference<ArtCache> held = new AtomicReference<>();
        // The follower reads its flight's deadline while it is counted: that read is where a test can look, on this
        // thread, without waiting for another one. It says the deadline is long past, so the follower gives up at once.
        long past = Duration.ofHours(1).toNanos();
        LongSupplier clock = () -> {
            if (!armed.get()) {
                return 0;
            }
            countsSeen.add(held.get().followers());
            if (!asked.getAndSet(true)) {
                nested.add(held.get().get(KEY, _ -> ArtAnswer.NO_ART));
            }
            return past;
        };
        ArtCache cache = new ArtCache(clock, limits(64, 16L * 1024 * 1024, 1));
        held.set(cache);
        List<ArtAnswer> followed = new ArrayList<>();

        ArtAnswer led = cache.get(KEY, _ -> {
            armed.set(true);
            followed.add(cache.get(KEY, _ -> ArtAnswer.NO_ART));
            armed.set(false);
            return ArtAnswer.NO_ART;
        });

        assertThat(led).isSameAs(ArtAnswer.NO_ART);
        assertThat(followed).containsExactly(ArtAnswer.TIMED_OUT);
        assertThat(countsSeen).containsExactly(1);
        assertThat(nested).containsExactly(ArtAnswer.BUSY);
        assertThat(cache.followers()).isZero();
    }

    @Test
    void theLoaderIsGivenTheFlightsDeadlineWhichIsTheFetchTimeoutFromTheStart() {
        ArtCache cache = cache();
        List<Deadline> given = new ArrayList<>();

        cache.get(KEY, deadline -> {
            given.add(deadline);
            return ArtAnswer.NO_ART;
        });

        assertThat(given).hasSize(1);
        assertThat(given.get(0).remaining()).isEqualTo(TestPatience.SOCKET);
    }

    @Test
    void aDeviceErrorIsKeptForTenSecondsExactly() {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        get(cache, KEY, loads, ArtAnswer.DEVICE_ERROR);

        ticker.advance(Duration.ofSeconds(10).minusNanos(1));
        assertThat(get(cache, KEY, loads, image(0))).isSameAs(ArtAnswer.DEVICE_ERROR);
        assertThat(loads).hasValue(1);

        ticker.advance(Duration.ofNanos(1));
        assertThat(get(cache, KEY, loads, image(0))).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void manyRequestsForOneKeyShareOneLoad() throws Exception {
        ArtCache cache = cache();
        AtomicInteger loads = new AtomicInteger();
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ArtAnswer answer = image(0);
        Future<ArtAnswer> leader = pool.submit(() -> cache.get(KEY, _ -> {
            loads.incrementAndGet();
            leaderIn.countDown();
            awaitLatch(release);
            return answer;
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        List<Future<ArtAnswer>> followers = new ArrayList<>();
        for (int count = 0; count < 5; count++) {
            followers.add(pool.submit(() -> cache.get(KEY, _ -> {
                loads.incrementAndGet();
                return ArtAnswer.NO_ART;
            })));
        }
        Eventually.await("five followers wait", () -> cache.followers() == 5);

        release.countDown();

        assertThat(leader.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isSameAs(answer);
        for (Future<ArtAnswer> follower : followers) {
            assertThat(follower.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isSameAs(answer);
        }
        assertThat(loads).hasValue(1);
        assertThat(cache.followers()).isZero();
    }

    @Test
    void theSeventeenthFollowerIsBusyAndTheSixteenAreNot() throws Exception {
        ArtCache cache = cache();
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ArtAnswer answer = image(0);
        Future<ArtAnswer> leader = pool.submit(() -> cache.get(KEY, _ -> {
            leaderIn.countDown();
            awaitLatch(release);
            return answer;
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        List<Future<ArtAnswer>> followers = new ArrayList<>();
        for (int count = 0; count < 16; count++) {
            followers.add(pool.submit(() -> cache.get(KEY, _ -> ArtAnswer.NO_ART)));
        }
        Eventually.await("sixteen followers wait", () -> cache.followers() == 16);

        ArtAnswer seventeenth = cache.get(KEY, _ -> ArtAnswer.NO_ART);

        assertThat(seventeenth).isSameAs(ArtAnswer.BUSY);
        assertThat(cache.followers()).isEqualTo(16);
        release.countDown();
        assertThat(leader.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isSameAs(answer);
        for (Future<ArtAnswer> follower : followers) {
            assertThat(follower.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isSameAs(answer);
        }
    }

    @Test
    void aLeaderWhoseLoadThrowsFailsItsFollowersAtOnceAndLeavesNothingBehind() throws Exception {
        ArtCache cache = cache();
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<ArtAnswer> leader = pool.submit(() -> cache.get(KEY, _ -> {
            leaderIn.countDown();
            awaitLatch(release);
            throw new IllegalStateException("boom");
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        Future<ArtAnswer> follower = pool.submit(() -> cache.get(KEY, _ -> ArtAnswer.NO_ART));
        Eventually.await("the follower waits", () -> cache.followers() == 1);

        release.countDown();

        assertThatThrownBy(() -> leader.get(TestPatience.SECONDS, TimeUnit.SECONDS)).hasRootCauseMessage("boom");
        assertThatThrownBy(() -> follower.get(TestPatience.SECONDS, TimeUnit.SECONDS))
            .hasRootCauseMessage("boom");
        assertThat(cache.followers()).isZero();
        assertThat(cache.get(KEY, _ -> ArtAnswer.NO_ART)).isSameAs(ArtAnswer.NO_ART);
    }

    @Test
    void aFollowerWaitsNoLongerThanTheFlightsDeadlineAndItsGrace() throws Exception {
        ArtCache cache = new ArtCache(ticker, limits(64, 16L * 1024 * 1024, 16), Duration.ZERO);
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<ArtAnswer> leader = pool.submit(() -> cache.get(KEY, _ -> {
            leaderIn.countDown();
            awaitLatch(release);
            return ArtAnswer.NO_ART;
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        ticker.advance(TestPatience.SOCKET.plusSeconds(1));

        ArtAnswer follower = cache.get(KEY, _ -> ArtAnswer.NO_ART);

        assertThat(follower).isSameAs(ArtAnswer.TIMED_OUT);
        assertThat(cache.followers()).isZero();
        release.countDown();
        leader.get(TestPatience.SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void aFollowerStillGetsTheAnswerOfALeaderThatFinishesJustPastTheDeadlineWithinTheGrace() throws Exception {
        // A long grace, so that only the answer can end the wait; production uses a quarter second.
        ArtCache cache = new ArtCache(ticker, limits(64, 16L * 1024 * 1024, 16), Duration.ofSeconds(30));
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Future<ArtAnswer> leader = pool.submit(() -> cache.get(KEY, _ -> {
            leaderIn.countDown();
            awaitLatch(release);
            return ArtAnswer.NO_ART;
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        ticker.advance(TestPatience.SOCKET.plusNanos(1));
        Future<ArtAnswer> follower = pool.submit(() -> cache.get(KEY, _ -> ArtAnswer.TIMED_OUT));
        while (cache.followers() == 0) {
            Thread.onSpinWait();
        }

        release.countDown();

        assertThat(follower.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isSameAs(ArtAnswer.NO_ART);
        assertThat(leader.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isSameAs(ArtAnswer.NO_ART);
    }

    @Test
    void theProductionGraceIsAQuarterSecond() {
        assertThat(ArtCache.POST_FETCH_GRACE).isEqualTo(Duration.ofMillis(250));
    }

    @Test
    void aFollowerThatIsInterruptedGivesUpAndKeepsTheFlag() throws Exception {
        ArtCache cache = cache();
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pool.submit(() -> cache.get(KEY, _ -> {
            leaderIn.countDown();
            awaitLatch(release);
            return ArtAnswer.NO_ART;
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        ArtAnswer[] result = new ArtAnswer[1];
        boolean[] flag = new boolean[1];
        Thread follower = new Thread(() -> {
            result[0] = cache.get(KEY, _ -> ArtAnswer.NO_ART);
            flag[0] = Thread.currentThread().isInterrupted();
        });
        follower.start();
        Eventually.await("the follower waits", () -> cache.followers() == 1);

        follower.interrupt();
        follower.join(TestPatience.PATIENCE);

        assertThat(result[0]).isSameAs(ArtAnswer.BUSY);
        assertThat(flag[0]).isTrue();
        assertThat(cache.followers()).isZero();
        release.countDown();
    }

    @Test
    void theLeaderRunsOnItsOwnThreadAndNoLockIsHeldDuringTheLoad() throws Exception {
        ArtCache cache = cache();
        CountDownLatch leaderIn = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        pool.submit(() -> cache.get(KEY, _ -> {
            leaderIn.countDown();
            awaitLatch(release);
            return ArtAnswer.NO_ART;
        }));
        assertThat(leaderIn.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

        Future<Integer> other = pool.submit(() -> {
            cache.get(new ArtCache.Key(PLAYER, "unrelated"), _ -> ArtAnswer.NO_ART);
            return cache.size();
        });

        assertThat(other.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isEqualTo(1);
        release.countDown();
    }

    @Test
    void aKeyNeverShowsItsContentInAString() {
        assertThat(new ArtCache.Key(PLAYER, "secretid")).hasToString("Key[redacted]");
    }

    private static void awaitLatch(CountDownLatch latch) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("The latch was never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
