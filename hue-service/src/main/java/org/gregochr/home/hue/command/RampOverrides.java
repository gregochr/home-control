package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What a lighting command does to the ramps it overrides on other groups (STEP-9 2.4, 2.3 C4, C7): it cancels each
 * ramp accepted before it on every overlapping group, and then waits for the point of that ramp that was already
 * running, before it sends its own call and before it takes the limiter, so its write always lands after any point of
 * a ramp it cancelled. The wait is bounded by the command's run deadline and never holds a lock.
 */
final class RampOverrides {

    private static final Logger LOG = LoggerFactory.getLogger(RampOverrides.class);

    /** The real time allowed past a wait's deadline for the scheduler to complete its future. */
    private static final Duration SLACK = Duration.ofSeconds(2);

    private RampOverrides() {
    }

    /**
     * Cancels the ramps a lighting command overrides on the groups that share lights with its own, and waits for the
     * points they had running. The command's own group needs nothing: its ramp is cancelled when the command is
     * accepted, and its points share the command's worker.
     *
     * @param command the command that is starting
     * @param context its context
     * @param current the current catalogue
     * @throws InterruptedException if interrupted while waiting
     */
    static void cancelOverlapping(QueuedCommand command, ExecutionContext context, Catalogue current)
            throws InterruptedException {
        if (command.spec().family().filter(HueFamilyProjection.LIGHTING::equals).isEmpty()) {
            return;
        }
        CommandLedger ledger = context.ledger();
        List<CompletableFuture<Void>> running = current.overlap().of(context.resource()).stream()
            .filter(other -> !HueKinds.HOME.equals(other))
            .map(other -> ledger.cancelRamp(other, CancelReason.OVERRIDDEN, command.id(),
                OptionalLong.of(command.sequence()))).toList();
        await(running, context.runDeadline());
    }

    /**
     * Waits for the running points the cancels returned, all within one deadline. One still running when it passes is
     * logged and left: the override goes on, as a sweep goes on past an older command that will not finish.
     *
     * @param running what each cancel returned
     * @param until when to stop waiting
     * @throws InterruptedException if interrupted while waiting
     */
    static void await(List<CompletableFuture<Void>> running, Deadline until) throws InterruptedException {
        for (CompletableFuture<Void> point : running) {
            Duration left = until.remaining();
            try {
                point.get(Math.max(0, left.toMillis()) + SLACK.toMillis(), TimeUnit.MILLISECONDS);
            } catch (ExecutionException e) {
                LOG.debug("A ramp point ended with an error while it was awaited", e.getCause());
            } catch (TimeoutException e) {
                LOG.warn("A ramp point was still running at the deadline of the command that overrides it");
            }
        }
    }
}
