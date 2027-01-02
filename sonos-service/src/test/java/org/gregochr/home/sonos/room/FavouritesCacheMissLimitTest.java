package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.Readings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A read that a missing alias asks for is allowed once per 30 seconds of monotonic time; everything else is not. */
class FavouritesCacheMissLimitTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    private final ManualClock clock = new ManualClock();
    private final List<Runnable> tasks = new ArrayList<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final FavouritesCache cache = new FavouritesCache(tasks::add, deadline -> {
        reads.incrementAndGet();
        return new CallResult.Ok<>(List.of());
    }, clock.ticker(), TIMEOUT, Readings.into(list -> { }));

    private void settle() {
        while (!tasks.isEmpty()) {
            tasks.remove(0).run();
        }
    }

    @Test
    void theWindowIsThirtySeconds() {
        assertThat(FavouritesCache.MISS_INTERVAL).isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void theFirstMissReadsTheFavouritesAgain() {
        cache.requestOnMiss();
        settle();

        assertThat(reads).hasValue(1);
    }

    @Test
    void aSecondMissJustInsideTheWindowDoesNotReadAndOneAtThirtySecondsDoes() {
        cache.requestOnMiss();
        settle();

        clock.advance(Duration.ofMillis(29_999));
        cache.requestOnMiss();
        settle();
        assertThat(reads).hasValue(1);

        clock.advance(Duration.ofMillis(1));
        cache.requestOnMiss();
        settle();
        assertThat(reads).hasValue(2);
    }

    @Test
    void aMissThatWasHeldBackDoesNotMoveTheWindow() {
        cache.requestOnMiss();
        settle();
        clock.advance(Duration.ofSeconds(20));
        cache.requestOnMiss();
        settle();

        clock.advance(Duration.ofSeconds(10));
        cache.requestOnMiss();
        settle();

        assertThat(reads).hasValue(2);
    }

    @Test
    void anEventAskedReadIsNotHeldBackByTheWindowAndDoesNotStartOne() {
        cache.requestOnMiss();
        settle();

        cache.favouritesChanged();
        settle();
        assertThat(reads).hasValue(2);

        cache.topologyChanged(Topologies.of(1, 1));
        settle();
        assertThat(reads).hasValue(3);

        cache.requestOnMiss();
        settle();
        assertThat(reads).hasValue(3);
    }

    @Test
    void anEventBeforeAnyMissDoesNotUseUpTheWindow() {
        cache.favouritesChanged();
        settle();

        cache.requestOnMiss();
        settle();

        assertThat(reads).hasValue(2);
    }

    @Test
    void aMissThatArrivesWhileAReadIsInFlightAfterTheWindowMakesExactlyOneMoreRead() {
        cache.requestOnMiss();
        clock.advance(Duration.ofSeconds(30));
        cache.requestOnMiss();
        cache.requestOnMiss();
        settle();

        assertThat(reads).hasValue(2);
    }

    @Test
    void aReadTheExecutorRefusedDoesNotHoldTheWindow() {
        AtomicInteger asked = new AtomicInteger();
        FavouritesCache refusing = new FavouritesCache(task -> {
            asked.incrementAndGet();
            throw new RejectedExecutionException("full");
        }, deadline -> new CallResult.Ok<>(List.of()), clock.ticker(), TIMEOUT, Readings.into(list -> { }));

        refusing.requestOnMiss();
        refusing.requestOnMiss();

        assertThat(asked).hasValue(2);
    }

    @Test
    void aReadThatStartedAndFailedStillHoldsTheWindow() {
        AtomicInteger asked = new AtomicInteger();
        FavouritesCache failing = new FavouritesCache(tasks::add, deadline -> {
            asked.incrementAndGet();
            return new CallResult.Unreachable<>(Reason.NO_ROUTE, Step.BROWSE);
        }, clock.ticker(), TIMEOUT, Readings.into(list -> { }));

        failing.requestOnMiss();
        settle();
        failing.requestOnMiss();
        settle();

        assertThat(asked).hasValue(1);
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyAReadThatFailedIsLogged(boolean failed) {
        List<Runnable> queued = new ArrayList<>();
        FavouritesCache reading = new FavouritesCache(queued::add, deadline -> failed
            ? new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.BROWSE) : new CallResult.Ok<>(List.of()),
            clock.ticker(), TIMEOUT, Readings.into(list -> { }));

        try (LogCapture log = new LogCapture(FavouritesCache.class)) {
            reading.request();
            queued.forEach(Runnable::run);

            assertThat(log.everything()).filteredOn(line -> line.contains("could not be read"))
                .hasSize(failed ? 1 : 0);
        }
    }
}
