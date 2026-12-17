package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThatCode;

import org.junit.jupiter.api.Test;

/** What a watch that does not care about a ramp's pausing phase does when told of it. */
class RampWatchDefaultsTest {

    @Test
    void aWatchThatSaysNothingOfThePausingPhaseIgnoresIt() {
        RampWatch watch = (previous, reported, ramp) -> WatchResult.NONE;

        assertThatCode(() -> watch.onPausing("before", "after", null)).doesNotThrowAnyException();
    }
}
