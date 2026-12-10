package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class EventuallyTest {

    @Test
    void returnsAsSoonAsTheConditionHolds() {
        AtomicInteger checks = new AtomicInteger();

        Eventually.await("the third check", () -> checks.incrementAndGet() == 3);

        assertThat(checks).hasValue(3);
    }

    @Test
    void doesNotCheckAgainOnceTheConditionHolds() {
        AtomicInteger checks = new AtomicInteger();

        Eventually.await("the first check", Duration.ofSeconds(1), () -> {
            checks.incrementAndGet();
            return true;
        });

        assertThat(checks).hasValue(1);
    }

    @Test
    void failsNamingWhatItWaitedForOnceThePatienceHasPassed() {
        AtomicInteger checks = new AtomicInteger();

        assertThatThrownBy(() -> Eventually.await("a thing that never happens", Duration.ofMillis(20), () -> {
            checks.incrementAndGet();
            return false;
        })).isInstanceOf(AssertionError.class).hasMessage("Gave up waiting for a thing that never happens");

        // How many polls fit in the 20 ms depends on the schedule, so only that it looked at least once is claimed;
        // that it keeps polling is proved by returnsAsSoonAsTheConditionHolds, which needs three checks.
        assertThat(checks.get()).isPositive();
    }
}
