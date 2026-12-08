package org.gregochr.home.platform.core.testing;

import java.util.random.RandomGenerator;

/** A random source that always answers the same double, so jitter is exact. */
public final class FixedRandom implements RandomGenerator {

    private final double value;

    /**
     * Creates the source.
     *
     * @param value what every {@code nextDouble} answers
     */
    public FixedRandom(double value) {
        this.value = value;
    }

    @Override
    public long nextLong() {
        throw new UnsupportedOperationException("Only nextDouble is used");
    }

    @Override
    public double nextDouble() {
        return value;
    }
}
