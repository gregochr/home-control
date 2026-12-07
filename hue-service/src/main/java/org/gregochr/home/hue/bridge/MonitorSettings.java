package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.Objects;

/**
 * Everything that sets the pace of the bridge monitor: the event-stream loop's settings, how often the liveness
 * probe runs (PLAN 6.3: every 30 s) and how often reconciliation runs (every 5 minutes).
 *
 * @param stream the event-stream loop's settings
 * @param probePeriod the time between liveness probes
 * @param reconcilePeriod the time between reconciliations
 */
public record MonitorSettings(StreamSettings stream, Duration probePeriod, Duration reconcilePeriod) {

    /**
     * Checks that every value is present and the periods positive.
     *
     * @param stream the stream settings
     * @param probePeriod the probe period
     * @param reconcilePeriod the reconciliation period
     */
    public MonitorSettings {
        Objects.requireNonNull(stream, "stream");
        requirePositive("probePeriod", probePeriod);
        requirePositive("reconcilePeriod", reconcilePeriod);
    }

    /**
     * Returns the production values.
     *
     * @return the defaults
     */
    public static MonitorSettings defaults() {
        return new MonitorSettings(StreamSettings.defaults(), Duration.ofSeconds(30), Duration.ofMinutes(5));
    }

    private static void requirePositive(String name, Duration value) {
        if (value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
