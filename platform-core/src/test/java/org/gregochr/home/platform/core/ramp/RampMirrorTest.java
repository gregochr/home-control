package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * A rising ramp is the falling ramp between the same levels played backwards, so for the curves whose points sit where
 * the value crosses each unit, a level's rising offset is the duration minus its falling offset, within the 1 ms of
 * {@code round(p * durationMs)} (docs/PLAN.md step 9, mirror tests).
 */
class RampMirrorTest {

    private static final long MINUTE = 60_000L;

    static Stream<Arguments> mirrored() {
        return Stream.of(
            Arguments.of(Curve.CUBIC, RampScales.GLIDING, 100.0, 0.0),
            Arguments.of(Curve.CUBIC, RampScales.GLIDING, 80.0, 20.0),
            Arguments.of(Curve.CUBIC, RampScales.STEPPED, 60.0, 0.0),
            Arguments.of(Curve.LOGARITHMIC, RampScales.STEPPED, 40.0, 0.0),
            Arguments.of(Curve.LOGARITHMIC, RampScales.STEPPED, 60.0, 0.0),
            Arguments.of(Curve.LOGARITHMIC, RampScales.STEPPED, 90.0, 30.0),
            Arguments.of(Curve.LOGARITHMIC, RampScales.GLIDING, 100.0, 0.0),
            Arguments.of(Curve.LINEAR, RampScales.GLIDING, 100.0, 0.0),
            Arguments.of(Curve.LINEAR, RampScales.GLIDING, 70.0, 30.0));
    }

    @ParameterizedTest(name = "{0} {2} to {3} on {1}")
    @MethodSource("mirrored")
    void aRisingLevelIsAtTheDurationMinusItsFallingOffset(Curve curve, Scale scale, double high, double low) {
        long duration = 35 * MINUTE;
        List<Point> falling = RampPlan.ofValues(curve, scale, high, low, null, null, duration).schedule().points();
        List<Point> rising = RampPlan.ofValues(curve, scale, low, high, null, null, duration).schedule().points();

        int matched = 0;
        for (Point fall : falling.subList(0, falling.size() - 1)) {
            Point rise = rising.stream().filter(point -> Math.abs(point.units() - fall.units()) < 1e-9)
                .findFirst().orElseThrow();
            assertThat((double) rise.offsetMs()).isCloseTo(duration - fall.offsetMs(), within(1.0));
            matched++;
        }
        assertThat(matched).isEqualTo(falling.size() - 1);
        assertThat(matched).isGreaterThan(10);
    }

    @ParameterizedTest(name = "{0} {2} to {3} on {1}")
    @MethodSource("mirrored")
    void theTwoDirectionsHaveTheSameLevelsExceptTheJumpToTheFirstReachableLevel(Curve curve, Scale scale,
                                                                                   double high, double low) {
        long duration = 35 * MINUTE;
        List<Point> falling = RampPlan.ofValues(curve, scale, high, low, null, null, duration).schedule().points();
        List<Point> rising = RampPlan.ofValues(curve, scale, low, high, null, null, duration).schedule().points();

        List<Double> fallingLevels = falling.subList(0, falling.size() - 1).stream().map(Point::units).toList();
        double top = scale.toUnits(high);
        List<Double> risingLevels = rising.stream().filter(point -> point.offsetMs() > 0)
            .map(Point::units).filter(units -> units < top - 1e-9).sorted().toList();

        assertThat(risingLevels).containsExactlyInAnyOrderElementsOf(fallingLevels);
    }
}
