package org.gregochr.home.platform.core.ramp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class ScheduleTest {

    private static final List<Point> TWO = List.of(new Point(1_000, 8.0, null), new Point(3_000, 4.0, null));

    private static Schedule gliding(List<Point> points) {
        return new Schedule(points, 0, 10.0, 0.0, 4_000, Stepping.GLIDING);
    }

    private static Schedule stepped(List<Point> points) {
        return new Schedule(points, 0, 10.0, 0.0, 4_000, Stepping.STEPPED);
    }

    @Test
    void aGlidingDeviceHasThePointsLinearlyInterpolated() {
        Schedule schedule = gliding(TWO);

        assertThat(schedule.unitsAt(0)).isEqualTo(10.0);
        assertThat(schedule.unitsAt(500)).isEqualTo(9.0);
        assertThat(schedule.unitsAt(1_000)).isEqualTo(8.0);
        assertThat(schedule.unitsAt(2_000)).isEqualTo(6.0);
        assertThat(schedule.unitsAt(3_000)).isEqualTo(4.0);
        assertThat(schedule.unitsAt(3_500)).isEqualTo(2.0);
        assertThat(schedule.unitsAt(3_999)).isCloseTo(0.004, within(1e-9));
        assertThat(schedule.unitsAt(4_000)).isEqualTo(0.0);
        assertThat(schedule.unitsAt(9_000)).isEqualTo(0.0);
    }

    @Test
    void aSteppingDeviceHasTheLastPointCrossed() {
        Schedule schedule = stepped(TWO);

        assertThat(schedule.unitsAt(0)).isEqualTo(10.0);
        assertThat(schedule.unitsAt(999)).isEqualTo(10.0);
        assertThat(schedule.unitsAt(1_000)).isEqualTo(8.0);
        assertThat(schedule.unitsAt(2_999)).isEqualTo(8.0);
        assertThat(schedule.unitsAt(3_000)).isEqualTo(4.0);
        assertThat(schedule.unitsAt(3_999)).isEqualTo(4.0);
        assertThat(schedule.unitsAt(4_000)).isEqualTo(0.0);
    }

    @Test
    void twoPointsAtTheSameOffsetTakeTheLaterOne() {
        Schedule schedule = gliding(List.of(new Point(1_000, 8.0, null), new Point(1_000, 6.0, null)));

        assertThat(schedule.unitsAt(1_000)).isEqualTo(6.0);
        assertThat(schedule.unitsAt(500)).isEqualTo(9.0);
    }

    @Test
    void aScheduleWithNoPointsHoldsItsStartUntilTheEnd() {
        Schedule schedule = new Schedule(List.of(), 0, 7.0, 7.0, 4_000, Stepping.GLIDING);

        assertThat(schedule.unitsAt(0)).isEqualTo(7.0);
        assertThat(schedule.unitsAt(2_000)).isEqualTo(7.0);
        assertThat(schedule.unitsAt(4_000)).isEqualTo(7.0);
    }

    @Test
    void resumingKeepsTheOriginalOffsetsOfThePointsStillToCome() {
        Schedule resumed = gliding(TWO).from(2_000);

        assertThat(resumed.points()).containsExactly(new Point(3_000, 4.0, null));
        assertThat(resumed.originMs()).isEqualTo(2_000);
        assertThat(resumed.startUnits()).isEqualTo(6.0);
        assertThat(resumed.unitsAt(2_000)).isEqualTo(6.0);
        assertThat(resumed.unitsAt(2_500)).isEqualTo(5.0);
        assertThat(resumed.unitsAt(3_500)).isEqualTo(2.0);
        assertThat(resumed.durationMs()).isEqualTo(4_000);
    }

    @Test
    void aPointAtTheResumeOffsetIsAlreadyApplied() {
        Schedule resumed = stepped(TWO).from(1_000);

        assertThat(resumed.points()).containsExactly(new Point(3_000, 4.0, null));
        assertThat(resumed.startUnits()).isEqualTo(8.0);
    }

    @Test
    void resumingBeforeTheOriginIsTakenAsTheOriginAndAtOrPastTheEndLeavesNothing() {
        Schedule resumed = gliding(TWO).from(2_000);

        assertThat(resumed.from(100).originMs()).isEqualTo(2_000);
        Schedule over = gliding(TWO).from(4_000);
        assertThat(over.points()).isEmpty();
        assertThat(over.startUnits()).isEqualTo(0.0);
        Schedule past = gliding(TWO).from(9_000);
        assertThat(past.originMs()).isEqualTo(4_000);
        assertThat(past.points()).isEmpty();
        assertThat(past.startUnits()).isEqualTo(0.0);
    }

    @Test
    void aCallLastsUntilTheNextPointAndNeverLessThanTheFloor() {
        Schedule schedule = gliding(List.of(new Point(1_000, 8.0, null), new Point(1_200, 6.0, null),
            new Point(3_000, 4.0, null)));

        assertThat(schedule.transitionAfterMs(0)).isEqualTo(Schedule.TRANSITION_FLOOR_MS);
        assertThat(schedule.transitionAfterMs(1)).isEqualTo(1_800);
        assertThat(schedule.transitionAfterMs(2)).isEqualTo(1_000);
        assertThat(Schedule.TRANSITION_FLOOR_MS).isEqualTo(500);
    }

    @Test
    void theLastPointsCallLastsToTheEndAtLeastTheFloor() {
        Schedule schedule = gliding(List.of(new Point(3_900, 4.0, null)));

        assertThat(schedule.transitionAfterMs(0)).isEqualTo(500);
        assertThat(gliding(List.of(new Point(1_000, 4.0, null))).transitionAfterMs(0)).isEqualTo(3_000);
        assertThatThrownBy(() -> schedule.transitionAfterMs(1)).isInstanceOf(IndexOutOfBoundsException.class);
    }

    @Test
    void thePointsCannotBeChangedAfterwards() {
        List<Point> points = new ArrayList<>(TWO);
        Schedule schedule = gliding(points);
        points.clear();

        assertThat(schedule.points()).hasSize(2);
        assertThatThrownBy(() -> schedule.points().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void aScheduleNeedsALengthAnOriginInsideItAndAStepping() {
        assertThatThrownBy(() -> new Schedule(List.of(), 0, 1.0, 1.0, 0, Stepping.GLIDING))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Schedule(List.of(), -1, 1.0, 1.0, 100, Stepping.GLIDING))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Schedule(List.of(), 101, 1.0, 1.0, 100, Stepping.GLIDING))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Schedule(List.of(), 0, 1.0, 1.0, 100, null))
            .isInstanceOf(NullPointerException.class);
        assertThat(new Schedule(List.of(), 100, 1.0, 1.0, 100, Stepping.GLIDING).originMs()).isEqualTo(100);
    }
}
