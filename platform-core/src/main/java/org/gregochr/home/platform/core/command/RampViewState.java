package org.gregochr.home.platform.core.command;

import java.math.BigDecimal;
import java.math.RoundingMode;

import org.gregochr.home.platform.core.state.RampState;

/** Builds the {@code ramp} member of a resource's state from a published ramp. */
final class RampViewState {

    private RampViewState() {
    }

    static RampState of(RampView ramp) {
        return new RampState(ramp.id().toString(), ramp.rampKey(), ramp.plan().curve().wire(),
            value(ramp, ramp.plan().fromUnits()), value(ramp, ramp.plan().toUnits()), ramp.plan().mirekFrom(),
            ramp.plan().mirekTo(), ramp.plan().durationMs(), ramp.startAt(), ramp.endAt(), ramp.thenOff(),
            stateOf(ramp.phase()), ramp.failures(), ramp.lastProblem());
    }

    private static BigDecimal value(RampView ramp, double units) {
        int decimals = ramp.plan().scale().valueDecimals();
        return BigDecimal.valueOf(ramp.plan().scale().toValue(units)).setScale(decimals, RoundingMode.HALF_UP);
    }

    private static RampState.Phase stateOf(RampView.Phase phase) {
        return switch (phase) {
            case SCHEDULED -> RampState.Phase.SCHEDULED;
            case RUNNING -> RampState.Phase.RUNNING;
            case ENDING, PAUSING -> RampState.Phase.ENDING;
        };
    }
}
