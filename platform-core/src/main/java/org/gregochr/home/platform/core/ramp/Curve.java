package org.gregochr.home.platform.core.ramp;

import java.util.Locale;

/**
 * The four named ramp curves. A curve is a falling shape {@code f(p)} over progress {@code p} in [0, 1], with
 * {@code f(0) = 1}, and its inverse; the arithmetic that places a point where the value crosses each unit is built on
 * those two. Nothing here knows a device, a clock or a scale.
 *
 * <p>{@link #WAKE} has no continuous shape: it is stepped by a formula (docs/PLAN.md step 9, docs/STEP-9.md 2.2), so
 * {@link #shape} and {@link #inverse} refuse it.
 */
public enum Curve {

    /** Cubic fall, {@code (1 - p)^3}: steep at first, then slow. liminal's "advanced" dusk curve. */
    CUBIC,

    /** Straight line, {@code 1 - p}. */
    LINEAR,

    /** Exponential fall, {@code e^(-4p)}. liminal's sleep curve; it does not reach zero at {@code p = 1}. */
    LOGARITHMIC,

    /** Stepped rise or fall at equal time gaps, by the wake formula. liminal's alarm. */
    WAKE;

    private static final double DECAY_RATE = 4.0;

    /**
     * Returns the name used on the wire and in the API.
     *
     * @return the lower-case name: {@code cubic}, {@code linear}, {@code logarithmic} or {@code wake}
     */
    public String wire() {
        return name().toLowerCase(Locale.ROOT);
    }

    /**
     * Tells whether this curve has a continuous shape that {@link #shape} and {@link #inverse} can evaluate.
     *
     * @return false for {@link #WAKE}, true for the others
     */
    public boolean isContinuous() {
        return this != WAKE;
    }

    /**
     * Returns the falling shape at a progress.
     *
     * @param progress progress in [0, 1]
     * @return the fraction of the range still to fall, 1 at the start
     * @throws UnsupportedOperationException for {@link #WAKE}, which has no continuous shape
     */
    public double shape(double progress) {
        return switch (this) {
            case CUBIC -> (1.0 - progress) * (1.0 - progress) * (1.0 - progress);
            case LINEAR -> 1.0 - progress;
            case LOGARITHMIC -> Math.exp(-DECAY_RATE * progress);
            case WAKE -> throw noShape();
        };
    }

    /**
     * Returns the progress at which the falling shape reaches a fraction: the inverse of {@link #shape}. A fraction
     * the curve never reaches gives a progress above 1 ({@link #LOGARITHMIC} for a fraction below {@code e^-4}).
     *
     * @param fraction the fraction of the range still to fall, in (0, 1]
     * @return the progress, 0 for a fraction of 1
     * @throws UnsupportedOperationException for {@link #WAKE}, which has no continuous shape
     */
    public double inverse(double fraction) {
        return switch (this) {
            case CUBIC -> 1.0 - Math.cbrt(fraction);
            case LINEAR -> 1.0 - fraction;
            case LOGARITHMIC -> -Math.log(fraction) / DECAY_RATE;
            case WAKE -> throw noShape();
        };
    }

    private static UnsupportedOperationException noShape() {
        return new UnsupportedOperationException("wake has no continuous shape");
    }
}
