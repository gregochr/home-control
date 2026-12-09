package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** The wall clock and the ticker travel together, and neither may be missing. */
class LinkClocksTest {

    private final ManualClock clock = new ManualClock();

    @Test
    void itHoldsTheTwoSourcesItWasGiven() {
        LinkClocks clocks = new LinkClocks(clock, clock.ticker());

        assertThat(clocks.clock()).isSameAs(clock);
        assertThat(clocks.ticker()).isSameAs(clock.ticker());
    }

    @Test
    void aMissingClockIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> new LinkClocks(null, clock.ticker()))
            .withMessage("clock");
    }

    @Test
    void aMissingTickerIsRefused() {
        assertThatNullPointerException().isThrownBy(() -> new LinkClocks(clock, null)).withMessage("ticker");
    }
}
