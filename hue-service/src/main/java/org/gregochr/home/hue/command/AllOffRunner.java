package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.Sweep;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import tools.jackson.databind.JsonNode;

/**
 * Runs {@code all-off} (PLAN 3.3, owner default O13). The queues are per group, so all-off on {@code bridge/home}
 * cannot reach a lighting command queued on a room, and the room would relight after it. So when it starts, before
 * it takes the bridge limiter, it
 * <ol>
 *   <li>supersedes the lighting commands queued on every room and zone that were accepted before it, one queue lock
 *       at a time;
 *   <li>waits for each older lighting command that was already running, all within <strong>one shared</strong> 10 s
 *       deadline; a command still running at the deadline is logged with its group, and all-off goes on;
 *   <li>sends one {@code grouped_light} PUT on the home group;
 *   <li>on success clears the settling values of every room and zone, since all were swept.
 * </ol>
 */
final class AllOffRunner {

    /** The longest all-off waits for older commands that are already running, in total. */
    static final Duration RUNNING_WAIT = Duration.ofSeconds(10);

    private static final Logger LOG = LoggerFactory.getLogger(AllOffRunner.class);
    private static final Duration FUTURE_SLACK = Duration.ofSeconds(2);

    private final BridgeClient client;
    private final BridgeOutcomes outcomes;
    private final Duration futureSlack;

    AllOffRunner(BridgeClient client, BridgeOutcomes outcomes) {
        this(client, outcomes, FUTURE_SLACK);
    }

    /** As above, with the real time allowed past a wait's deadline for the scheduler to complete it. */
    AllOffRunner(BridgeClient client, BridgeOutcomes outcomes, Duration futureSlack) {
        this.client = client;
        this.outcomes = outcomes;
        this.futureSlack = futureSlack;
    }

    Outcome.Executed run(CommandId id, long sequence, AllOffSpec spec, ExecutionContext context, Catalogue catalogue)
            throws InterruptedException {
        CommandLedger ledger = context.ledger();
        Deadline waitUntil = Deadline.after(context.ticker(), RUNNING_WAIT);
        cancelRamps(ledger, catalogue, id, sequence, waitUntil);
        awaitOlder(ledger, sweep(ledger, catalogue, id), waitUntil, context);
        if (catalogue.homeGroupedLightId() == null) {
            return new Outcome.Failed(new Problem(ProblemType.DEVICE_ERROR, "Device error",
                "The bridge has no group for the whole home", Map.of()));
        }
        long since = outcomes.mark();
        BridgeResult<JsonNode> result = client.putGroupedLight(catalogue.homeGroupedLightId(),
            PutBodies.groupedLight(spec, null), context.runDeadline());
        Outcome.Executed outcome = outcomes.settle(result, since);
        if (outcome instanceof Outcome.Succeeded) {
            catalogue.groups().forEach(group -> ledger.clearSettling(group.resource()));
        }
        return outcome;
    }

    /**
     * Cancels the ramp on every room and zone that was accepted before this all-off, then waits for the point each had
     * running, so no ramp point lands after the sweep's off call. It goes first: the sweep would otherwise supersede a
     * queued ramp command instead of cancelling it.
     */
    private static void cancelRamps(CommandLedger ledger, Catalogue catalogue, CommandId id, long sequence,
            Deadline waitUntil)
            throws InterruptedException {
        List<CompletableFuture<Void>> running = catalogue.groups().stream()
            .map(group -> ledger.cancelRamp(group.resource(), CancelReason.ALL_OFF, id,
                OptionalLong.of(sequence))).toList();
        RampOverrides.await(running, waitUntil);
    }

    /** One queue lock at a time: every room and zone, and the older command still running on it, if any. */
    private static List<Older> sweep(CommandLedger ledger, Catalogue catalogue, CommandId id) {
        List<Older> running = new ArrayList<>();
        for (Catalogue.Group group : catalogue.groups()) {
            Sweep swept = ledger.supersedeQueued(group.resource(), HueFamilyProjection.LIGHTING, id);
            swept.runningBefore().ifPresent(older -> running.add(new Older(group.resource(), older)));
        }
        return running;
    }

    private void awaitOlder(CommandLedger ledger, List<Older> running, Deadline waitUntil,
            ExecutionContext context) throws InterruptedException {
        for (Older older : running) {
            Duration left = waitUntil.remaining();
            if (!left.isPositive()) {
                stillRunning(older);
                continue;
            }
            CompletableFuture<CommandStatus> done = ledger.await(older.command(), left);
            try {
                CommandStatus status = done.get(left.plus(futureSlack).toMillis(), TimeUnit.MILLISECONDS);
                if (status.phase() != CommandStatus.Phase.FINAL) {
                    stillRunning(older);
                }
            } catch (ExecutionException e) {
                LOG.debug("An older lighting command on {} had already expired", older.group().path());
            } catch (TimeoutException e) {
                stillRunning(older);
            }
        }
    }

    private static void stillRunning(Older older) {
        LOG.warn("An older lighting command on {} was still running at the all-off deadline", older.group().path());
    }

    /** An older lighting command that was running on a group when the sweep reached it. */
    private record Older(ResourceId group, CommandId command) {
    }
}
