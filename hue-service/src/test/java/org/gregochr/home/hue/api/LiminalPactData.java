package org.gregochr.home.hue.api;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.RampState;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** The values liminal's pact names for a dusk fade, built from the service's own types, for the provider test. */
final class LiminalPactData {

    static final String LIMINAL = "liminal";
    static final Instant STARTS = Instant.parse("2026-12-14T22:00:00Z");
    static final Instant ENDS = STARTS.plusSeconds(2100);
    static final String COMMAND_ID = "00000000-0000-4000-8000-000000000042";

    private LiminalPactData() {
    }

    /**
     * The wall clock the ramp window reads: 20 minutes into the dusk fade the pact's re-post interaction names
     * ({@code startAt} 2026-12-14T22:00:00Z, "started 20 minutes ago"), so a start in the past is judged as the
     * consumer saw it.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class AtTheDuskFade {

        @Bean
        @Primary
        RampWindow duskWindow() {
            return new RampWindow(Clock.fixed(STARTS.plusSeconds(1200), ZoneOffset.UTC), Duration.ofHours(1),
                Duration.ofHours(4));
        }
    }

    /** A running dusk fade whose last point failed. */
    static RampState rampWithAFailedPoint() {
        return new RampState(COMMAND_ID, "dusk-9f2c1e", "cubic", new BigDecimal("60.00"), new BigDecimal("0.00"), 222,
            500, 2_100_000L, STARTS, ENDS, true, RampState.Phase.RUNNING, 2,
            new RampState.LastProblem("urn:home-control:problem:device-timeout", "ramp/end"));
    }

    static CommandEventData succeeded() {
        return new CommandEventData(COMMAND_ID, "ramp", CommandEventStatus.SUCCEEDED, null, false, null, LIMINAL,
            STARTS, STARTS, ENDS, null, null);
    }

    static CommandEventData failed() {
        return new CommandEventData(COMMAND_ID, "ramp", CommandEventStatus.FAILED, null, null,
            new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout", "The bridge did not answer in time",
                Map.of("failedStep", "ramp/end")), LIMINAL, STARTS, STARTS, ENDS, null, null);
    }
}
