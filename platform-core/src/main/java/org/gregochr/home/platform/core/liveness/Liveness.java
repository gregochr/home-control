package org.gregochr.home.platform.core.liveness;

import java.util.Objects;

/**
 * The result of one liveness check: healthy, or failing with a reason that is safe to log.
 *
 * @param healthy whether the check passed
 * @param reason why it failed; null when healthy
 */
public record Liveness(boolean healthy, String reason) {

    /** The result of a check that passed. */
    public static final Liveness HEALTHY = new Liveness(true, null);

    /**
     * Checks that a failing result has a reason and a healthy one has none.
     *
     * @throws NullPointerException if the check is failing and {@code reason} is null
     * @throws IllegalArgumentException if the check is healthy and {@code reason} is not null
     */
    public Liveness {
        if (healthy) {
            if (reason != null) {
                throw new IllegalArgumentException("A healthy check has no reason");
            }
        } else {
            Objects.requireNonNull(reason, "reason");
        }
    }

    /**
     * Returns a failing result.
     *
     * @param reason why the check failed
     * @return the result
     */
    public static Liveness failing(String reason) {
        return new Liveness(false, reason);
    }
}
