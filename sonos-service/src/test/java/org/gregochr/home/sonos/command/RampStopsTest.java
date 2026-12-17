package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.junit.jupiter.api.Test;

/** What is remembered of the rooms seen stopped while their ramp was being paused. */
class RampStopsTest {

    private static CommandId id(long n) {
        return new CommandId(new UUID(0L, n));
    }

    @Test
    void aRampIsSeenOnlyOnceItHasBeenNoted() {
        RampStops stops = new RampStops();

        assertThat(stops.seen(id(1))).isFalse();
        stops.note(id(1));

        assertThat(stops.seen(id(1))).isTrue();
        assertThat(stops.seen(id(2))).isFalse();
    }

    @Test
    void theOldestRampIsForgottenFirstWhenTheMemoryIsFull() {
        RampStops stops = new RampStops();
        for (long n = 1; n <= 257; n++) {
            stops.note(id(n));
        }

        assertThat(stops.seen(id(1))).as("forgotten, so it is only paused again").isFalse();
        assertThat(stops.seen(id(2))).isTrue();
        assertThat(stops.seen(id(257))).isTrue();
    }
}
