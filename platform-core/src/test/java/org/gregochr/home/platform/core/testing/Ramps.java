package org.gregochr.home.platform.core.testing;

import java.math.BigDecimal;
import java.time.Instant;

import org.gregochr.home.platform.core.state.RampState;

/**
 * Real {@link RampState} values for tests of the wire shape. No ramp can be created until step 9c, so a provider
 * test that must show a service's own codec writing a ramp builds the value here and puts it in the state store.
 */
public final class Ramps {

    private static final String COMMAND_ID = "00000000-0000-4000-8000-000000000042";
    private static final Instant STARTS = Instant.parse("2026-12-14T22:00:00Z");

    private Ramps() {
    }

    /**
     * A running Hue ramp: a percentage with two decimals, a colour temperature, and no failed point.
     *
     * @return the ramp
     */
    public static RampState hue() {
        return new RampState(COMMAND_ID, "dusk-1", "cubic", new BigDecimal("60.00"), new BigDecimal("0.00"), 222,
            500, 2_100_000L, STARTS, STARTS.plusSeconds(2100), true, RampState.Phase.RUNNING, 0, null);
    }

    /**
     * A running Sonos ramp: whole volume levels, no colour temperature, and one failed point.
     *
     * @return the ramp
     */
    public static RampState sonos() {
        return new RampState(COMMAND_ID, "sleep-1", "logarithmic", new BigDecimal(40), BigDecimal.ZERO, null, null,
            1_500_000L, STARTS, STARTS.plusSeconds(1500), true, RampState.Phase.RUNNING, 1,
            new RampState.LastProblem("urn:home-control:problem:device-timeout", "ramp/end"));
    }
}
