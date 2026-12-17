package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;

/**
 * The point lane of one resource's queue (STEP-9 2.3): the points waiting to run, the one that is running, and the
 * future that completes when the running one is done. Touched only under the queue's lock, except the future, which
 * the queue completes after it has released the lock.
 */
final class RampPoints {

    private final List<QueuedCommand> queued = new ArrayList<>();
    private RampPoint running;
    private long runningSequence;
    private CompletableFuture<Void> done = CompletableFuture.completedFuture(null);

    void add(QueuedCommand point) {
        queued.add(point);
    }

    boolean isEmpty() {
        return queued.isEmpty();
    }

    /** The oldest point, which comes first when it was accepted before the head of the user's queue. */
    QueuedCommand first() {
        return queued.getFirst();
    }

    QueuedCommand removeFirst() {
        return queued.removeFirst();
    }

    List<QueuedCommand> snapshot() {
        return List.copyOf(queued);
    }

    /** A point has been taken to run. */
    void begin(RampPoint point, long sequence) {
        running = point;
        runningSequence = sequence;
        done = new CompletableFuture<>();
    }

    /**
     * The running point has finished.
     *
     * @return the future to complete once the lock is released, which the overrides wait on
     */
    CompletableFuture<Void> end() {
        running = null;
        return done;
    }

    /** Completes when the running point, if any, has finished. */
    CompletableFuture<Void> done() {
        return done;
    }

    /** True while a step or the end of the ramp is running: it may have set a transition the ramp has not seen. */
    boolean runs(CommandId rampId) {
        return running != null && running.kind() != RampPoint.Kind.HOLD && running.rampId().equals(rampId);
    }

    /** Fences and drops the steps and the end of a ramp, and fences its running point. */
    void dropRamp(CommandId rampId) {
        drop(point -> point.kind() != RampPoint.Kind.HOLD && point.rampId().equals(rampId));
        if (running != null && running.kind() != RampPoint.Kind.HOLD && running.rampId().equals(rampId)) {
            running.fence();
        }
    }

    /**
     * Fences and drops the holds a later command of the hold's family beats, and fences a running one. Only a hold
     * accepted before {@code olderThan}, when it is present, is beaten: a hold a newer command accepted stays.
     */
    void supersedeHolds(Predicate<RampPoint.Hold> beaten, OptionalLong olderThan) {
        Predicate<RampPoint> test = point -> point.target().filter(beaten).isPresent();
        queued.removeIf(command -> {
            RampPoint point = (RampPoint) command.spec();
            boolean matched = test.test(point) && acceptedBefore(command.sequence(), olderThan);
            if (matched) {
                point.fence();
            }
            return matched;
        });
        if (running != null && test.test(running) && acceptedBefore(runningSequence, olderThan)) {
            running.fence();
        }
    }

    private static boolean acceptedBefore(long sequence, OptionalLong limit) {
        return limit.isEmpty() || sequence < limit.getAsLong();
    }

    /** Fences and drops the holds that a command accepted now beats, and fences a running one. */
    void supersedeHoldsOverriddenBy(CommandSpec command) {
        supersedeHolds(hold -> RampEffect.overriding(hold.family(), command).isPresent(), OptionalLong.empty());
    }

    /**
     * Fences and drops every point, and fences the running one, which will never report: its wait is over.
     *
     * @return the future to complete once the lock is released, which the overrides wait on
     */
    CompletableFuture<Void> clear() {
        drop(point -> true);
        if (running != null) {
            running.fence();
            running = null;
        }
        return done;
    }

    private void drop(Predicate<RampPoint> which) {
        queued.removeIf(command -> {
            RampPoint point = (RampPoint) command.spec();
            boolean matched = which.test(point);
            if (matched) {
                point.fence();
            }
            return matched;
        });
    }
}
