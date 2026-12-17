package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * One call of a ramp to its device, as an internal command (STEP-9 2.3). Points run in a separate lane of the
 * resource's queue: on the resource's worker, in order with the user's commands, but never in the outcome store, the
 * event ring or {@code GET /v1/commands}, and never combined, superseded or planned through
 * {@link CommandSpec#onRamp}. A point has no family, so no family match can select one.
 *
 * <p>A service's executor runs a point like any command and returns {@code Succeeded} with a {@link PointApplied}
 * when the call reached the device, a {@code Succeeded} without it when it skipped the call, or a {@code Failed}.
 * Before it sends, and again after it has waited for the limiter or a device lock, it must check {@link #fenced()}:
 * a fenced point sends nothing, because the ramp that issued it was cancelled and its override is on its way.
 */
public final class RampPoint implements CommandSpec {

    /** What a point is for. */
    public enum Kind {
        /** A call along the curve. */
        STEP,
        /**
         * The call that lands on the target, and applies {@code thenOff}. An {@code END} taken again for a ramp that
         * is already past its commit point (the pause failed and is retried) keeps it committed, and the executor
         * goes straight to the pause without writing the level again.
         */
        END,
        /** A detached call that stops a gliding device where it is, after the ramp was deleted. */
        HOLD
    }

    /**
     * Where a hold stops the device. It is fixed when the ramp is deleted.
     *
     * @param units the level, in the ramp's units
     * @param mirek the colour temperature, or null
     * @param family the family of the ramp it came from, which a later command of that family beats
     * @param sendsLevel whether the hold sets the level: false for a ramp that never changed it
     */
    public record Hold(double units, Integer mirek, CommandFamily family, boolean sendsLevel) {

        /**
         * A hold that sets the level.
         *
         * @param units the level, in the ramp's units
         * @param mirek the colour temperature, or null
         * @param family the family of the ramp it came from
         */
        public Hold(double units, Integer mirek, CommandFamily family) {
            this(units, mirek, family, true);
        }

        /**
         * Checks the family.
         *
         * @throws NullPointerException if it is null
         */
        public Hold {
            Objects.requireNonNull(family, "family");
        }
    }

    private final CommandId rampId;
    private final long plannedTick;
    private final Kind kind;
    private final Hold hold;
    private volatile boolean fenced;

    private RampPoint(CommandId rampId, long plannedTick, Kind kind, Hold hold) {
        this.rampId = Objects.requireNonNull(rampId, "rampId");
        this.plannedTick = plannedTick;
        this.kind = Objects.requireNonNull(kind, "kind");
        this.hold = hold;
    }

    /**
     * Makes a call along the curve, or the end.
     *
     * @param rampId the ramp command the point belongs to
     * @param plannedTick when the pacer planned it, on the ticker
     * @param kind {@link Kind#STEP} or {@link Kind#END}
     * @return the point
     * @throws IllegalArgumentException if the kind is {@link Kind#HOLD}
     */
    public static RampPoint of(CommandId rampId, long plannedTick, Kind kind) {
        if (kind == Kind.HOLD) {
            throw new IllegalArgumentException("A hold carries its target: use hold()");
        }
        return new RampPoint(rampId, plannedTick, kind, null);
    }

    /**
     * Makes a hold.
     *
     * @param rampId the ramp command it came from
     * @param plannedTick when it was made, on the ticker
     * @param target where it stops the device
     * @return the point
     */
    public static RampPoint hold(CommandId rampId, long plannedTick, Hold target) {
        return new RampPoint(rampId, plannedTick, Kind.HOLD, Objects.requireNonNull(target, "target"));
    }

    /**
     * Returns the ramp command the point belongs to.
     *
     * @return its ID
     */
    public CommandId rampId() {
        return rampId;
    }

    /**
     * Returns when the pacer planned the point.
     *
     * @return the tick
     */
    public long plannedTick() {
        return plannedTick;
    }

    /**
     * Returns what the point is for.
     *
     * @return the kind
     */
    public Kind kind() {
        return kind;
    }

    /**
     * Returns where a hold stops the device.
     *
     * @return the target of a {@link Kind#HOLD}, empty for the other kinds
     */
    public Optional<Hold> target() {
        return Optional.ofNullable(hold);
    }

    /**
     * Tells whether the point must send nothing: its ramp was cancelled or replaced, or its hold was beaten by a later
     * command. A fenced point that is already running finishes as skipped, and the command that fenced it waits for
     * it before it sends its own call (STEP-9 2.3, C7).
     *
     * @return true once fenced; never true again to false
     */
    public boolean fenced() {
        return fenced;
    }

    void fence() {
        fenced = true;
    }

    @Override
    public String name() {
        return "ramp-" + kind.name().toLowerCase(Locale.ROOT);
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.empty();
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of();
    }

    @Override
    public boolean readsAtRunTime() {
        return false;
    }

    @Override
    public Optional<Duration> staleAfter() {
        return Optional.empty();
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return Optional.empty();
    }

    @Override
    public RampEffect onRamp(CommandFamily rampFamily) {
        return RampEffect.NONE;
    }

    @Override
    public Object desired(Object before) {
        return before;
    }

    @Override
    public String toString() {
        return name() + " of " + rampId;
    }
}
