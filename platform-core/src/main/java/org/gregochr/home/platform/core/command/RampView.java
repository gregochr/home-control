package org.gregochr.home.platform.core.command;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.gregochr.home.platform.core.state.RampState;

/**
 * An immutable snapshot of a resource's ramp slot (STEP-9 2.3). The queue builds a new one at the end of every critical
 * section that changes the slot, and publishes it in its view, so a lock-free reader (the runner, the pacers, a
 * point's executor, {@code status}) sees one consistent ramp and never a slot half-changed. A view read before a
 * rebase keeps its old plan and bases.
 *
 * <p>{@code startAt} and {@code endAt} are wall instants for clients; everything the service waits on is on the ticker
 * ({@code startTick}, {@code endTick}). {@code endAt} is {@code startAt} plus the duration, so never before it.
 *
 * @param slot which ramp it is
 * @param course the plan and when it runs
 * @param watching where it is in its life, and what the watch has seen
 * @param calls how its calls are going
 * @param nudges the nudges it knows of
 */
public record RampView(Slot slot, Course course, Watching watching, Calls calls, Nudges nudges) {

    /**
     * Which ramp it is.
     *
     * @param command the ramp command
     * @param resource the resource the ramp runs on
     * @param startedAt when the command started resolving, for its status
     * @param rampKey the client's idempotency key
     * @param fingerprint the normalised body the key was posted with
     */
    public record Slot(QueuedCommand command, ResourceId resource, Instant startedAt, String rampKey,
            String fingerprint) {
    }

    /**
     * The plan and when it runs.
     *
     * @param plan the curve and levels, from the level it is on now (a rebase replaces it)
     * @param schedule the plan's points
     * @param startAt when the plan starts, on the wall clock
     * @param startTick when the plan starts, on the ticker
     * @param endTick when the plan ends, on the ticker
     * @param thenOff true if the device is switched off or paused at the end
     * @param noop true if the ramp started where it ends
     */
    public record Course(RampPlan plan, Schedule schedule, Instant startAt, long startTick, long endTick,
            boolean thenOff, boolean noop) {
    }

    /**
     * Where the ramp is in its life, and what the watch has seen.
     *
     * @param phase where the ramp is in its life
     * @param armed true once a call has landed: before that, nothing the device reports is an outside change
     * @param observed true once the watch has seen the device in the state the ramp drives it to
     * @param onPending true while the calls must still carry "turn on"
     * @param beforeUnits the level before the ramp
     * @param aimPrev the call before last's aim, or null if fewer than two have landed
     * @param aimLast the last call's aim, or null if none has landed
     * @param history the aims that landed and the aims in doubt, for a watch of long transitions
     */
    public record Watching(Phase phase, boolean armed, boolean observed, boolean onPending, double beforeUnits,
            Double aimPrev, Double aimLast, AimHistory history) {
    }

    /**
     * How the ramp's calls are going.
     *
     * @param failures how many points in a row failed
     * @param lastProblem the last failed point's problem, or null
     * @param pointInFlight true while a point of the ramp is queued or running
     * @param landsAtTick when the last call's device-side transition ends, on the ticker
     * @param retryAfterTick the earliest tick the end may be tried again after one that did not land, or null
     */
    public record Calls(int failures, RampState.LastProblem lastProblem, boolean pointInFlight, long landsAtTick,
            Long retryAfterTick) {
    }

    /**
     * The nudges the ramp knows of.
     *
     * @param bases for each resource the ramp writes, the sequence its own writes there are compared against
     * @param marks the nudges whose rebase is on its way, by the nudge's command
     */
    public record Nudges(Map<ResourceId, Long> bases, Map<CommandId, Mark> marks) {

        /** Copies the maps. */
        public Nudges {
            bases = Map.copyOf(bases);
            marks = Map.copyOf(marks);
        }
    }

    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** Where a ramp is in its life. */
    public enum Phase {
        /** Before the first point. */
        SCHEDULED,
        /** The first point has been issued. */
        RUNNING,
        /** The end point has been taken. */
        ENDING,
        /** The device is being paused at the end: the commit point, after which the ramp can no longer be cancelled. */
        PAUSING;

        /**
         * Tells whether the ramp is at its end.
         *
         * @return true for {@link #ENDING} and {@link #PAUSING}
         */
        public boolean ending() {
            return this == ENDING || this == PAUSING;
        }
    }

    /**
     * A nudge whose rebase has been announced and not yet applied.
     *
     * @param member the resource the nudge wrote
     * @param tick when the mark was made, on the ticker
     */
    public record Mark(ResourceId member, long tick) {
    }

    /**
     * Returns the command.
     *
     * @return the command
     */
    public QueuedCommand command() {
        return slot.command();
    }

    /**
     * Returns the resource.
     *
     * @return the resource
     */
    public ResourceId resource() {
        return slot.resource();
    }

    /**
     * Returns the startedAt.
     *
     * @return the startedAt
     */
    public Instant startedAt() {
        return slot.startedAt();
    }

    /**
     * Returns the rampKey.
     *
     * @return the rampKey
     */
    public String rampKey() {
        return slot.rampKey();
    }

    /**
     * Returns the fingerprint.
     *
     * @return the fingerprint
     */
    public String fingerprint() {
        return slot.fingerprint();
    }

    /**
     * Returns the plan.
     *
     * @return the plan
     */
    public RampPlan plan() {
        return course.plan();
    }

    /**
     * Returns the schedule.
     *
     * @return the schedule
     */
    public Schedule schedule() {
        return course.schedule();
    }

    /**
     * Returns the startAt.
     *
     * @return the startAt
     */
    public Instant startAt() {
        return course.startAt();
    }

    /**
     * Returns the startTick.
     *
     * @return the startTick
     */
    public long startTick() {
        return course.startTick();
    }

    /**
     * Returns the endTick.
     *
     * @return the endTick
     */
    public long endTick() {
        return course.endTick();
    }

    /**
     * Returns the thenOff.
     *
     * @return the thenOff
     */
    public boolean thenOff() {
        return course.thenOff();
    }

    /**
     * Returns the noop.
     *
     * @return the noop
     */
    public boolean noop() {
        return course.noop();
    }

    /**
     * Returns the phase.
     *
     * @return the phase
     */
    public Phase phase() {
        return watching.phase();
    }

    /**
     * Returns the armed.
     *
     * @return the armed
     */
    public boolean armed() {
        return watching.armed();
    }

    /**
     * Returns the observed.
     *
     * @return the observed
     */
    public boolean observed() {
        return watching.observed();
    }

    /**
     * Returns the onPending.
     *
     * @return the onPending
     */
    public boolean onPending() {
        return watching.onPending();
    }

    /**
     * Returns the beforeUnits.
     *
     * @return the beforeUnits
     */
    public double beforeUnits() {
        return watching.beforeUnits();
    }

    /**
     * Returns the failures.
     *
     * @return the failures
     */
    public int failures() {
        return calls.failures();
    }

    /**
     * Returns the lastProblem.
     *
     * @return the lastProblem
     */
    public RampState.LastProblem lastProblem() {
        return calls.lastProblem();
    }

    /**
     * Returns the pointInFlight.
     *
     * @return the pointInFlight
     */
    public boolean pointInFlight() {
        return calls.pointInFlight();
    }

    /**
     * Returns the landsAtTick.
     *
     * @return the landsAtTick
     */
    public long landsAtTick() {
        return calls.landsAtTick();
    }

    /**
     * Returns the retryAfterTick.
     *
     * @return the retryAfterTick
     */
    public Long retryAfterTick() {
        return calls.retryAfterTick();
    }

    /**
     * Returns the bases.
     *
     * @return the bases
     */
    public Map<ResourceId, Long> bases() {
        return nudges.bases();
    }

    /**
     * Returns the marks.
     *
     * @return the marks
     */
    public Map<CommandId, Mark> marks() {
        return nudges.marks();
    }

    /**
     * Returns the ramp command's ID.
     *
     * @return the ID
     */
    public CommandId id() {
        return command().id();
    }

    /**
     * Returns the ramp command's acceptance sequence.
     *
     * @return the sequence
     */
    public long sequence() {
        return command().sequence();
    }

    /**
     * Returns the ramp command's family, which decides what overrides it.
     *
     * @return the family
     */
    public CommandFamily family() {
        return command().spec().family().orElseThrow();
    }

    /**
     * Returns when the plan ends, on the wall clock, derived from its start and its duration.
     *
     * @return the end, never before {@link #startAt()}
     */
    public Instant endAt() {
        return startAt().plusMillis(plan().durationMs());
    }

    /**
     * Returns how far into the plan a tick is.
     *
     * @param tick a reading of the ticker
     * @return the offset in milliseconds, from 0 (before the start) to the duration (at or after the end)
     */
    public long offsetMs(long tick) {
        long offset = Math.floorDiv(tick - startTick(), NANOS_PER_MILLI);
        return Math.max(0, Math.min(plan().durationMs(), offset));
    }

    /**
     * Returns the curve's level at a tick.
     *
     * @param tick a reading of the ticker
     * @return the level, in units
     */
    public double unitsAt(long tick) {
        return schedule().unitsAt(offsetMs(tick));
    }

    /**
     * Returns the colour temperature at a tick.
     *
     * @param tick a reading of the ticker
     * @return the colour temperature, or null if the ramp has none
     */
    public Integer mirekAt(long tick) {
        return plan().mirekAt((double) offsetMs(tick) / plan().durationMs());
    }

    /**
     * Returns the sequence a resource's own writes are compared against: the ramp's acceptance sequence until a
     * rebase raised it for that resource.
     *
     * @param member the resource
     * @return the sequence
     */
    public long base(ResourceId member) {
        return bases().getOrDefault(member, sequence());
    }

    /**
     * Tells whether a nudge on a resource has announced its rebase and not yet applied it.
     *
     * @param member the resource
     * @param nowTick the ticker's reading
     * @param limitNanos how long a mark lives
     * @return true if a live mark is held for the resource
     */
    public boolean liveMark(ResourceId member, long nowTick, long limitNanos) {
        return marks().values().stream().anyMatch(m -> m.member().equals(member) && nowTick - m.tick() <= limitNanos);
    }

    /**
     * Returns the aim before the last, for judging a report: the level before the ramp until two calls have landed.
     *
     * @return the aim, in units
     */
    public double prevAim() {
        return watching.aimPrev() != null ? watching.aimPrev() : beforeUnits();
    }

    /**
     * Returns the last aim, for judging a report: the level before the ramp until a call has landed.
     *
     * @return the aim, in units
     */
    public double aim() {
        return watching.aimLast() != null ? watching.aimLast() : beforeUnits();
    }

    /**
     * Tells whether the ramp can still be cancelled: after the commit point nothing can.
     *
     * @return false once the device is being paused
     */
    public boolean cancellable() {
        return phase() != Phase.PAUSING;
    }

    /**
     * Returns the ramp as the {@code ramp} member of the resource's state.
     *
     * @return the state
     */
    public RampState state() {
        return new RampState(id().toString(), rampKey(), plan().curve().wire(), value(plan().fromUnits()),
            value(plan().toUnits()), plan().mirekFrom(), plan().mirekTo(), plan().durationMs(), startAt(), endAt(),
            thenOff(), stateOf(phase()), failures(), lastProblem());
    }

    /**
     * Describes the command as it runs: a ramp is {@code running} from its install to its final outcome.
     *
     * @return the status
     */
    public CommandStatus status() {
        return new CommandStatus(id(), command().spec().name(), CommandStatus.Phase.RUNNING, null,
            command().clientId(), command().enqueuedAt(), startedAt(), null);
    }

    private BigDecimal value(double units) {
        int decimals = plan().scale().valueDecimals();
        return BigDecimal.valueOf(plan().scale().toValue(units)).setScale(decimals, RoundingMode.HALF_UP);
    }

    private static RampState.Phase stateOf(Phase phase) {
        return switch (phase) {
            case SCHEDULED -> RampState.Phase.SCHEDULED;
            case RUNNING -> RampState.Phase.RUNNING;
            case ENDING, PAUSING -> RampState.Phase.ENDING;
        };
    }
}
