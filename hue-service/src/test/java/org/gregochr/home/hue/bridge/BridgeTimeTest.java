package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Waiter;
import org.junit.jupiter.api.Test;

/** What the bridge client takes from its surroundings: every part is required and handed on unchanged. */
class BridgeTimeTest {

    private final ManualClock manual = new ManualClock();
    private final Clock clock = manual;
    private final LongSupplier ticker = manual.ticker();
    private final Waiter waiter = new AdvancingWaiter(manual);
    private final RandomGenerator random = new FixedRandom(0.5);

    @Test
    void everyPartIsRequired() {
        assertThatThrownBy(() -> new BridgeTime(null, ticker, waiter, random)).hasMessageContaining("clock");
        assertThatThrownBy(() -> new BridgeTime(clock, null, waiter, random)).hasMessageContaining("ticker");
        assertThatThrownBy(() -> new BridgeTime(clock, ticker, null, random)).hasMessageContaining("waiter");
        assertThatThrownBy(() -> new BridgeTime(clock, ticker, waiter, null)).hasMessageContaining("random");
    }

    @Test
    void thePartsAreHandedOnUnchanged() {
        BridgeTime time = new BridgeTime(clock, ticker, waiter, random);

        assertThat(time.clock()).isSameAs(clock);
        assertThat(time.ticker()).isSameAs(ticker);
        assertThat(time.waiter()).isSameAs(waiter);
        assertThat(time.random()).isSameAs(random);
    }
}
