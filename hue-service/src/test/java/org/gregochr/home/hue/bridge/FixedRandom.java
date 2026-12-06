package org.gregochr.home.hue.bridge;

import java.util.random.RandomGenerator;

/** A random source that always answers the same double, so jitter is exact. */
final class FixedRandom implements RandomGenerator {

    private final double value;

    FixedRandom(double value) {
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
