package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Schedule;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * A resource's ramp slot (STEP-9 2.3): the mutable state of the ramp that is installed. It is touched only under the
 * owning queue's lock, and the queue publishes {@link #view()}, an immutable copy, at the end of every critical
 * section that changes it.
 */
final class ActiveRamp {

    /** How long past its end the ramp keeps trying to land (STEP-9 2.8). */
    static final Duration END_GRACE = Duration.ofSeconds(60);

    /** The least gap between two tries of an end that did not land (STEP-9 2.8). */
    static final Duration END_RETRY = Duration.ofMillis(250);

    private static final long NANOS_PER_MILLI = 1_000_000L;

    /** What a point's result did to the ramp. */
    enum Verdict {
        /** The ramp carries on. */
        CONTINUE,
        /** The end landed. */
        SUCCEEDED,
        /** The end did not land in time. */
        FAILED
    }

    private long lastRebaseStamp = Long.MIN_VALUE;
    private final QueuedCommand command;
    private final ResourceId resource;
    private final RampStart start;
    private final long endTick;
    private final Instant startedAt;
    private final Map<ResourceId, Long> bases = new LinkedHashMap<>();
    private final Map<CommandId, RampView.Mark> marks = new LinkedHashMap<>();
    private RampPlan plan;
    private Schedule schedule;
    private Instant startAt;
    private long startTick;
    private RampView.Phase phase = RampView.Phase.SCHEDULED;
    private boolean armed;
    private boolean observed;
    private boolean onPending;
    private final WatchedAims aims;
    private int failures;
    private Problem lastProblem;
    private boolean pointInFlight;
    private long landsAtTick;
    private Long retryAfterTick;
    private RampView cached;

    ActiveRamp(QueuedCommand command, ResourceId resource, Instant startedAt, long startedTick,
            RampStart start) {
        this.command = command;
        this.resource = resource;
        this.start = start;
        this.startedAt = startedAt;
        this.plan = start.plan();
        this.schedule = plan.schedule();
        this.startAt = start.startAt();
        this.startTick = start.startTick();
        this.endTick = start.startTick() + Ticker.nanos(Duration.ofMillis(plan.durationMs()));
        this.onPending = start.onPending();
        this.aims = new WatchedAims(start.beforeUnits(), start.beforeHigh());
        this.landsAtTick = startedTick;
        bases.put(resource, command.sequence());
        start.members().forEach(member -> bases.put(member, command.sequence()));
    }

    CommandId id() {
        return command.id();
    }

    QueuedCommand command() {
        return command;
    }

    Instant startedAt() {
        return startedAt;
    }

    long sequence() {
        return command.sequence();
    }

    boolean noop() {
        return start.noop();
    }

    boolean committed() {
        return phase == RampView.Phase.PAUSING;
    }

    boolean ending() {
        return phase.ending();
    }

    boolean pointInFlight() {
        return pointInFlight;
    }

    boolean matches(RampCommand spec) {
        return start.rampKey().equals(spec.rampKey()) && start.fingerprint().equals(spec.fingerprint());
    }

    /** The reason a command accepted now ends this ramp, if it does. */
    Optional<CancelReason> overriddenBy(CommandSpec spec) {
        return RampEffect.overriding(command.spec().family().orElseThrow(), spec);
    }

    boolean hasKey(String rampKey) {
        return start.rampKey().equals(rampKey);
    }

    /** Whether the device finishes its last call more than {@code margin} after {@code nowTick}, and glides. */
    boolean glidesBeyond(long nowTick, Duration margin) {
        return glides() && landsAtTick - nowTick > Ticker.nanos(margin);
    }

    /** Whether the device glides between calls, so a long transition goes on after the ramp is gone. */
    boolean glides() {
        return plan.scale().gliding();
    }

    /** Takes the first point of a run: from now the ramp is running, once its start has come. */
    void issuing(long nowTick) {
        if (phase == RampView.Phase.SCHEDULED && nowTick - startTick >= 0) {
            phase = RampView.Phase.RUNNING;
        }
        pointInFlight = true;
        cached = null;
    }

    /** A point that was issued could not start, so another may be issued. */
    void pointDropped() {
        pointInFlight = false;
        cached = null;
    }

    /** The end point has been taken. A retried end of a ramp already past its commit point keeps it committed. */
    void endTaken() {
        if (phase != RampView.Phase.PAUSING) {
            phase = RampView.Phase.ENDING;
            cached = null;
        }
    }

    boolean hasMember(ResourceId member) {
        return bases.containsKey(member);
    }

    /** The commit point of a Sonos end: from here the ramp can no longer be cancelled. */
    boolean commitPausing() {
        if (phase != RampView.Phase.ENDING) {
            return false;
        }
        phase = RampView.Phase.PAUSING;
        cached = null;
        return true;
    }

    void observed() {
        observed = true;
        cached = null;
    }

    /**
     * The call about to be sent aims at {@code units}: the band covers it now, before the result is taken. The band
     * stays anchored on the last aim that landed, however many attempts of one call are sent.
     */
    void aimed(double units) {
        aims.aimed(units);
        cached = null;
    }

    /** The call in progress certainly did not apply what it aimed at: its aims leave the band. */
    void aimRefused() {
        aims.takeBack();
        cached = null;
    }

    /** Takes a point's result. */
    Verdict pointDone(RampPoint.Kind kind, Outcome.Executed result, long nowTick) {
        pointInFlight = false;
        cached = null;
        Optional<PointApplied> applied = PointApplied.of(result);
        applied.ifPresentOrElse(point -> landed(point, nowTick), () -> aims.takeBackIfRefused(result));
        boolean landed = applied.isPresent();
        aims.callOver();
        if (result instanceof Outcome.Failed failed) {
            failures++;
            lastProblem = failed.problem();
        }
        if (kind != RampPoint.Kind.END) {
            return Verdict.CONTINUE;
        }
        if (landed) {
            return Verdict.SUCCEEDED;
        }
        retryAfterTick = nowTick + Ticker.nanos(END_RETRY);
        return nowTick - (endTick + Ticker.nanos(END_GRACE)) > 0 ? Verdict.FAILED : Verdict.CONTINUE;
    }

    /**
     * True if an end that did not land has outlived its grace with no point in flight, so the ramp has failed whether
     * or not the pacer ever lets another point through.
     */
    boolean endGraceExpired(long nowTick) {
        return retryAfterTick != null && !pointInFlight && nowTick - (endTick + Ticker.nanos(END_GRACE)) > 0;
    }

    /** The problem the ramp ends with when its end never landed. */
    Problem lastProblem() {
        return lastProblem;
    }

    private void landed(PointApplied applied, long nowTick) {
        failures = 0;
        lastProblem = null;
        armed = true;
        aims.landed(applied.units(), applied.landsAtTick(), applied.transitionNanos(), nowTick);
        landsAtTick = applied.landsAtTick();
        if (applied.carriedOn()) {
            onPending = false;
        }
    }

    /**
     * Carries on from a new level: the same curve over the time that is left, to the same end. A ramp that has not
     * started, or whose end is reached, is left as it is.
     *
     * @return true if the plan was replaced
     */
    private boolean rebase(int units, long nowTick) {
        long offsetMs = Math.floorDiv(nowTick - startTick, NANOS_PER_MILLI);
        if (offsetMs < 0 || offsetMs >= plan.durationMs()) {
            return false;
        }
        double level = Math.max(plan.scale().lowestUnit(), Math.min(plan.scale().highestUnit(), units));
        plan = plan.rebase(level, offsetMs);
        schedule = plan.schedule();
        startTick += offsetMs * NANOS_PER_MILLI;
        startAt = startAt.plusMillis(offsetMs);
        cached = null;
        return true;
    }

    /**
     * Carries on from the level a nudge left, unless a nudge that settled after it has already moved the ramp: a
     * nudge that is followed up late must not roll the ramp back to a level that is no longer on the device. The
     * stamp orders nudges by when they settled (the order their writes reached the devices), not when they were
     * accepted. A stamp is taken once per settle, so the same one arriving again is a repeat and does nothing.
     *
     * @return true if the plan was replaced
     */
    boolean rebaseFrom(int units, long nowTick, long settleStamp) {
        if (settleStamp <= lastRebaseStamp) {
            return false;
        }
        lastRebaseStamp = settleStamp;
        return rebase(units, nowTick);
    }

    /** Raises one resource's base to a nudge's own sequence, so the nudge is not read as an override. */
    void raiseBase(ResourceId member, long sequence) {
        bases.merge(member, sequence, Math::max);
        cached = null;
    }

    void mark(CommandId nudge, ResourceId member, long nowTick) {
        marks.put(nudge, new RampView.Mark(member, nowTick));
        cached = null;
    }

    boolean unmark(CommandId nudge) {
        cached = null;
        return marks.remove(nudge) != null;
    }

    /** Drops the marks that outlived their nudge: a leak delays an override by this long and never for ever. */
    void expireMarks(long nowTick, long limitNanos) {
        if (marks.values().removeIf(mark -> nowTick - mark.tick() > limitNanos)) {
            cached = null;
        }
    }

    RampView view() {
        if (cached == null) {
            Double[] watched = aims.watched();
            cached = new RampView(new RampView.Slot(command, resource, startedAt, start.rampKey(), start.fingerprint()),
                new RampView.Course(plan, schedule, startAt, startTick, endTick, start.thenOff(), start.noop()),
                new RampView.Watching(phase, armed, observed, onPending, start.beforeUnits(), watched[0], watched[1],
                    aims.history(), start.beforeHigh()),
                new RampView.Calls(failures, Problems.lastProblemOf(lastProblem), pointInFlight, landsAtTick,
                    retryAfterTick),
                new RampView.Nudges(bases, marks));
        }
        return cached;
    }
}
