package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;

/** Reads an outcome the way a test asserts on it. */
public final class Outcomes {

    private Outcomes() {
    }

    /** The problem of a failed outcome. */
    public static Problem problem(Outcome outcome) {
        assertThat(outcome).isInstanceOf(Outcome.Failed.class);
        return ((Outcome.Failed) outcome).problem();
    }

    /** What a successful outcome applied. */
    public static Object applied(Outcome outcome) {
        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        return ((Outcome.Succeeded) outcome).applied();
    }

    /** Whether a successful outcome changed nothing. */
    public static boolean noop(Outcome outcome) {
        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        return ((Outcome.Succeeded) outcome).noop();
    }
}
