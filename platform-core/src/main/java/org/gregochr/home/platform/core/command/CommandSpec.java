package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.state.CancelReason;

/**
 * A service's description of one command type. The platform never sees a device type: queueing, supersession,
 * combining, {@code desired} and settling are all driven by this contract (docs/STEP-2.md "Command specs").
 *
 * <p><strong>Every hook must be pure and non-blocking.</strong> {@link #covers}, {@link #combineWith} and
 * {@link #desired} run under a resource's queue lock: they must not block, lock, do I/O or call into the queues.
 * They must also return the same answer for equal arguments, because the planner may call them more than once.
 * {@code CancelOut} may only be returned for pairs whose net effect is exactly nothing (a Hue toggle pair);
 * {@code group/toggle} and {@code playpause} pairs never cancel, because their end state can differ from the start.
 *
 * <p>Invariants, checked at enqueue with {@link IllegalStateException}: a command with a family that
 * {@link #readsAtRunTime()} must depend on its own family; a command with no family has no desired value
 * ({@link #desired} returns its argument) and is never superseded.
 */
public interface CommandSpec {

    /**
     * Returns the command's name, for logs and outcomes ({@code volume-up}).
     *
     * @return the name
     */
    String name();

    /**
     * Returns the state this command replaces wholesale; empty for relative commands.
     *
     * @return the family, or empty
     */
    Optional<CommandFamily> family();

    /**
     * Returns the families whose state this command reads or acts through.
     *
     * @return the families the command depends on
     */
    Set<CommandFamily> dependsOn();

    /**
     * Tells whether the command reads state when it starts (toggle, playpause, group/toggle).
     *
     * @return true if it reads at run time
     */
    boolean readsAtRunTime();

    /**
     * Returns how long the command may wait before it is dropped as stale, measured from enqueue to start.
     *
     * @return the limit, or empty if the command is never stale
     */
    Optional<Duration> staleAfter();

    /**
     * Tells whether this command leaves nothing of an earlier command's effect worth keeping. Asked only for
     * commands of the same family.
     *
     * @param earlier an earlier queued command of the same family
     * @return true if this command makes the earlier one pointless
     */
    boolean covers(CommandSpec earlier);

    /**
     * Combines this command with the adjacent, earlier queued command.
     *
     * @param earlierAdjacent the last queued command
     * @return a merged spec, a cancel-out, or empty to leave both as they are
     */
    Optional<Combination> combineWith(CommandSpec earlierAdjacent);

    /**
     * Tells whether the command applies its result to {@code reported} itself, before it succeeds, so that no
     * settling value should follow it. A command that re-reads the device and publishes what it read before it
     * returns (a Sonos regroup) has nothing left to wait for, and a settling window set after its locks are released
     * could be undone by another command's regroup in between and then outlive it. The same is true of a command
     * with no target of its own to wait for (a Hue restore, whose {@link #desired} is the value before it). Most
     * commands settle, so the default is false.
     *
     * @return true if the command's own result is already in the reported state when it succeeds, or if it has no
     *     target of its own to wait for
     */
    default boolean settlesOnApply() {
        return false;
    }

    /**
     * Tells whether this command's target only carries forward the state before it, and so is no evidence of its
     * own (a brightness step, which the device applies to what it finds, assumes that a group is on). When such a
     * command succeeds, a settling value of its family that still exists takes the command's target and keeps its
     * own timer; if there is none, none is created, and the report decides what comes next. It does not clear its
     * own family through {@link #dependsOn()} either. Asked only for a command with a family, with the state it
     * started from.
     *
     * @param before the family's state just before the command, or null if unknown
     * @return true if success must not hold the family's state any longer than it was held already
     */
    default boolean carriesOver(Object before) {
        return false;
    }

    /**
     * Returns how long this command's result may stay in {@code desired} without a matching report. A command
     * whose effect takes longer than the queue's default to show in a report (a Hue fade) names its own limit.
     *
     * @return the limit, or empty for the queue's {@link QueueConfig#settleTimeout()}
     */
    default Optional<Duration> settleTimeout() {
        return Optional.empty();
    }

    /**
     * Returns this command's target for its family.
     *
     * @param before the family's state just before the command, or null if unknown
     * @return the target, or null if unknown; for a command with no family, {@code before} itself
     */
    Object desired(Object before);

    /**
     * What this command, once accepted, does to a ramp of {@code ramping} (STEP-9 2.5): by default it overrides the
     * ramp when it is of the same family (a nudge or a new set), and leaves it alone otherwise. A command that is a
     * relative nudge returns {@link RampEffect.Rebase}.
     *
     * @param ramping the family the ramp writes
     * @return the effect
     */
    default RampEffect onRamp(CommandFamily ramping) {
        return family().filter(ramping::equals).isPresent()
            ? new RampEffect.Cancel(CancelReason.OVERRIDDEN)
            : RampEffect.NONE;
    }
}
