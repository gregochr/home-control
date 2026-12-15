package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * The properties every curve has in both directions on both kinds of device, over the durations from one second to
 * four hours (docs/STEP-9.md section 5, "Formula").
 */
class RampFormulaTest {

    private static final long SECOND = 1_000L;
    private static final long MINUTE = 60_000L;
    private static final long FOUR_HOURS = 4 * 60 * MINUTE;
    private static final double SAME = 1e-9;

    static Stream<Arguments> plans() {
        List<Arguments> plans = new ArrayList<>();
        for (Curve curve : Curve.values()) {
            for (long duration : new long[] {SECOND, 25 * MINUTE, FOUR_HOURS}) {
                add(plans, curve, RampScales.GLIDING, 60.0, 0.0, duration);
                add(plans, curve, RampScales.GLIDING, 0.0, 60.0, duration);
                add(plans, curve, RampScales.GLIDING, 100.0, 10.0, duration);
                add(plans, curve, RampScales.GLIDING, 10.0, 100.0, duration);
                add(plans, curve, RampScales.GLIDING, 59.84, 0.0, duration);
                add(plans, curve, RampScales.STEPPED, 60.0, 0.0, duration);
                add(plans, curve, RampScales.STEPPED, 0.0, 60.0, duration);
                add(plans, curve, RampScales.STEPPED, 100.0, 7.0, duration);
                add(plans, curve, RampScales.STEPPED, 7.0, 100.0, duration);
            }
        }
        return plans.stream();
    }

    private static void add(List<Arguments> plans, Curve curve, Scale scale, double from, double to, long duration) {
        RampPlan plan = RampPlan.ofValues(curve, scale, from, to, null, null, duration);
        plans.add(Arguments.of(curve + " " + from + "->" + to + " over " + duration + " ms on "
            + scale.stepping(), plan));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plans")
    void offsetsAreMonotonicAndInsideTheRamp(String name, RampPlan plan) {
        List<Point> points = plan.schedule().points();

        assertThat(points).isNotEmpty();
        long previous = 0;
        for (Point point : points) {
            assertThat(point.offsetMs()).isGreaterThanOrEqualTo(previous).isLessThanOrEqualTo(plan.durationMs());
            previous = point.offsetMs();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plans")
    void theLastPointLandsExactlyOnTheTargetAtTheDuration(String name, RampPlan plan) {
        Point last = plan.schedule().points().getLast();

        assertThat(last.offsetMs()).isEqualTo(plan.durationMs());
        assertThat(last.units()).isEqualTo(plan.toUnits());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plans")
    void everyLevelLiesBetweenTheStartAndTheTargetAndMovesTheWayTheRampGoes(String name, RampPlan plan) {
        double direction = Math.signum(plan.toUnits() - plan.fromUnits());
        double previous = plan.fromUnits();
        for (Point point : plan.schedule().points()) {
            assertThat((point.units() - previous) * direction).isGreaterThanOrEqualTo(-SAME);
            assertThat((plan.toUnits() - point.units()) * direction).isGreaterThanOrEqualTo(-SAME);
            previous = point.units();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plans")
    void aSteppingDeviceHasNoGapUnderTheFloorAndAGlidingOneNoCallUnderIt(String name, RampPlan plan) {
        Schedule schedule = plan.schedule();
        if (plan.scale().stepping() == Stepping.STEPPED) {
            long previous = 0;
            for (int i = 0; i < schedule.points().size(); i++) {
                long offset = schedule.points().get(i).offsetMs();
                boolean immediate = i == 0 && offset == 0;
                if (!immediate && plan.durationMs() >= 2 * Schedule.TRANSITION_FLOOR_MS) {
                    assertThat(offset - previous).isGreaterThanOrEqualTo(Schedule.TRANSITION_FLOOR_MS);
                }
                previous = offset;
            }
        } else {
            for (int i = 0; i < schedule.points().size(); i++) {
                assertThat(schedule.transitionAfterMs(i)).isGreaterThanOrEqualTo(Schedule.TRANSITION_FLOOR_MS);
            }
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plans")
    void aRisingRampFromOffTurnsTheLightOnAtItsFirstPoint(String name, RampPlan plan) {
        if (plan.fromUnits() < SAME && plan.toUnits() > SAME) {
            assertThat(plan.schedule().points().getFirst().units()).isGreaterThan(0.0);
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("plans")
    void theValueAtTheStartIsTheStartAndAtTheEndIsTheTarget(String name, RampPlan plan) {
        Schedule schedule = plan.schedule();

        assertThat(schedule.startUnits()).isEqualTo(plan.fromUnits());
        assertThat(schedule.unitsAt(plan.durationMs())).isEqualTo(plan.toUnits());
        assertThat(schedule.unitsAt(0)).isBetween(Math.min(plan.fromUnits(), plan.toUnits()),
            Math.max(plan.fromUnits(), plan.toUnits()));
    }
}
