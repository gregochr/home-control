package org.gregochr.home.sonos.command;

/**
 * The limits a volume ramp runs under.
 *
 * @param maxActive how many other rooms may have a ramp installed when a ramp starts
 * @param markLifeNanos how long a nudge's mark on a member lives, in ticker nanoseconds (the queues' liveness limit)
 * @param stops what the watch has seen of rooms whose ramp is being paused, which the end's executor asks
 */
public record SonosRampSettings(int maxActive, long markLifeNanos, RampStops stops) {

    /** The production limits: 16 rooms, and the queues' default liveness limit of 60 s. */
    public static final SonosRampSettings DEFAULT = new SonosRampSettings(16, 60_000_000_000L);

    /**
     * The limits, with a memory of stops of their own.
     *
     * @param maxActive how many other rooms may have a ramp installed when a ramp starts
     * @param markLifeNanos how long a nudge's mark lives
     */
    public SonosRampSettings(int maxActive, long markLifeNanos) {
        this(maxActive, markLifeNanos, new RampStops());
    }

    /**
     * Checks the limits.
     *
     * @throws IllegalArgumentException if a limit is not positive
     */
    public SonosRampSettings {
        if (maxActive < 1 || markLifeNanos < 1 || stops == null) {
            throw new IllegalArgumentException("a ramp limit is positive: " + maxActive + ", " + markLifeNanos);
        }
    }
}
