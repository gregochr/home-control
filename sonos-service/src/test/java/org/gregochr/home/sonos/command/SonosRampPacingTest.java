package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.command.AimHistory;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.Point;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.junit.jupiter.api.Test;

/**
 * When a Sonos volume ramp's calls are due (docs/STEP-9.md 2.2, 2.3; F9-1): a ramp that has not been called is first
 * due at its origin, so its start level is written at once, and after that the next call is the first point strictly
 * after the last one.
 */
class SonosRampPacingTest {

    private static final long SECOND = 1_000_000_000L;
    private static final long START = 10 * SECOND;
    private static final ResourceId ROOM = new ResourceId(ResourceKey.of("sonos"), ResourceKind.of("rooms"),
        ResourceKey.of("lounge"));

    private final SonosRampPacing pacing = new SonosRampPacing();

    @Test
    void aFreshRisingLinearRampIsDueAtItsStartAndThenAtItsFirstPoint() {
        RampView ramp = view(plan(Curve.LINEAR, 11, 40, 60_000).schedule(), START, false, 0);
        long first = START + ramp.schedule().points().get(0).offsetMs() * 1_000_000L;

        assertThat(pacing.nextCall(ramp, START)).as("due at its start, not at the first point").contains(START);
        assertThat(pacing.choose(List.of(ramp), START)).containsExactly(ramp);
        assertThat(pacing.nextCall(ramp, START)).as("after the start call, the first point").contains(first);
        assertThat(first).isGreaterThan(START);
    }

    @Test
    void aRisingLogarithmicRampWhosePointIsAtItsOriginGetsExactlyOneCallThere() {
        Schedule schedule = plan(Curve.LOGARITHMIC, 0, 60, 60_000).schedule();
        assertThat(schedule.points().get(0).offsetMs()).as("the curve jumps at once").isZero();
        RampView ramp = view(schedule, START, false, 0);

        assertThat(pacing.nextCall(ramp, START)).contains(START);
        pacing.choose(List.of(ramp), START);

        assertThat(pacing.nextCall(ramp, START)).as("not a second call at the origin")
            .hasValueSatisfying(tick -> assertThat(tick).isGreaterThan(START));
    }

    @Test
    void aFirstPointWithinTheTransitionFloorOfTheOriginIsTheFirstCall() {
        long firstOffset = Schedule.TRANSITION_FLOOR_MS - 250;
        Schedule schedule = new Schedule(List.of(new Point(firstOffset, 1, null)), 0, 0, 40, 10_000,
            Stepping.STEPPED);
        RampView ramp = view(schedule, START, false, 0);

        assertThat(pacing.nextCall(ramp, START)).as("no start call a floor's width before the point")
            .contains(START + firstOffset * 1_000_000L);
    }

    @Test
    void aFirstPointExactlyTheFloorFromTheOriginStillGetsAStartCall() {
        Schedule schedule = new Schedule(List.of(new Point(Schedule.TRANSITION_FLOOR_MS, 12, null)), 0, 11, 20,
            10_000, Stepping.STEPPED);
        RampView ramp = view(schedule, START, false, 0);

        assertThat(pacing.nextCall(ramp, START)).contains(START);
    }

    @Test
    void aRampResumedAtAnOffsetIsFirstDueAtThatOffset() {
        Schedule schedule = plan(Curve.LINEAR, 40, 20, 20_000).schedule().from(5_000);
        assertThat(schedule.originMs()).isEqualTo(5_000);
        RampView ramp = view(schedule, START, false, 0);

        assertThat(pacing.nextCall(ramp, START)).contains(START + 5 * SECOND);
    }

    @Test
    void aRampWithAFutureStartIsDueAtItsStartTickAndNotBefore() {
        long future = START + 30 * SECOND;
        RampView ramp = view(plan(Curve.LINEAR, 40, 20, 20_000).schedule(), future, false, 0);

        assertThat(pacing.nextCall(ramp, START)).contains(future);
    }

    @Test
    void aStartCallThatWasDeclinedIsStillDue() {
        RampView ramp = view(plan(Curve.LINEAR, 40, 20, 20_000).schedule(), START, false, 0);
        pacing.choose(List.of(ramp), START);

        pacing.declined(ramp);

        assertThat(pacing.nextCall(ramp, START)).contains(START);
    }

    @Test
    void anArmedRampIsNeverGivenAStartCall() {
        RampView ramp = view(plan(Curve.LINEAR, 40, 20, 20_000).schedule(), START, true, START);

        assertThat(pacing.nextCall(ramp, START)).as("the first point strictly after the last call")
            .contains(START + 2 * SECOND);
    }

    @Test
    void aStartCallThatFailedAndNeverArmedTheRampIsNotRepeatedAtOnceButIsAfterFiveMinutes() {
        RampView ramp = view(plan(Curve.LINEAR, 40, 20, 20_000).schedule(), START, false, 0);
        pacing.choose(List.of(ramp), START);

        assertThat(pacing.nextCall(ramp, START)).as("no immediate repeat").contains(START + 2 * SECOND);

        long later = START + 5L * 60 * SECOND + 1;
        pacing.choose(List.of(), later);

        assertThat(pacing.nextCall(ramp, later)).as("a benign retry once it is forgotten").contains(START);
    }

    private static RampPlan plan(Curve curve, int from, int to, long durationMs) {
        return RampPlan.ofValues(curve, SonosScales.VOLUME, from, to, null, null, durationMs);
    }

    private static RampView view(Schedule schedule, long startTick, boolean armed, long landsAtTick) {
        RampPlan plan = plan(Curve.LINEAR, 40, 20, schedule.durationMs());
        QueuedCommand command = new QueuedCommand(new RampSpec(new RampRequest("k", Curve.LINEAR, 40, 20,
            schedule.durationMs(), null, false)), new CommandId(UUID.randomUUID()), ROOM, Instant.EPOCH, "client");
        RampView.Phase phase = armed ? RampView.Phase.RUNNING : RampView.Phase.SCHEDULED;
        long endTick = startTick + schedule.durationMs() * 1_000_000L;
        return new RampView(new RampView.Slot(command, ROOM, Instant.EPOCH, "k", "fp"),
            new RampView.Course(plan, schedule, Instant.EPOCH, startTick, endTick, false, false),
            new RampView.Watching(phase, armed, false, false, 40, null, null,
                new AimHistory(List.of(), List.of(), false), 40),
            new RampView.Calls(0, null, false, landsAtTick, null),
            new RampView.Nudges(Map.of(), Map.of()));
    }
}
