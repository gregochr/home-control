package org.gregochr.home.platform.web.endpoint;

import java.net.URI;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.command.PreferWait;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.web.problem.ProblemResponses;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.context.request.async.DeferredResult;

/**
 * Builds the responses of command endpoints, so every service answers a command the same way.
 *
 * <p>A command returns <strong>202</strong> with {@code {"commandId","status"}} and {@code Location}, where
 * {@code status} is the command's real status at that moment. With {@code Prefer: wait=N} (N at most 10 s) the
 * request waits for the final outcome instead, on a {@link DeferredResult} so no request thread is held. A merged
 * command follows to its survivor; a command superseded by another does not (docs/PLAN.md section 3.2):
 *
 * <table>
 *   <caption>The response to a wait</caption>
 *   <tr><th>Final status<th>Response
 *   <tr><td>succeeded<td>200
 *   <tr><td>failed<td>its problem
 *   <tr><td>dropped_stale<td>409 {@code stale}
 *   <tr><td>abandoned<td>503 {@code shutting-down}
 *   <tr><td>superseded<td>200 with the original status, {@code intoCommandId} and the survivor's
 *       {@code finalStatus}
 *   <tr><td>cancelled<td>200 with the status {@code cancelled}, its {@code cancelReason} and, where one did, the
 *       {@code byCommandId} that cancelled it
 *   <tr><td>the wait ran out<td>202 with {@code Location}, without {@code Preference-Applied}
 *   <tr><td>a ramp that started (the ramp endpoint only)<td>202 with {@code status: running}, {@code Location} and
 *       {@code Preference-Applied: wait}
 * </table>
 *
 * <p>Every answer to a wait except the last carries {@code Preference-Applied: wait}.
 */
public final class CommandResponses {

    /** The header that tells a client its {@code Prefer: wait} was honoured. */
    public static final String PREFERENCE_APPLIED = "Preference-Applied";

    private static final String WAIT = "wait";
    private static final String COMMANDS = "/v1/commands/";

    /** A DeferredResult outlives the wait it serves by this much, so the wait's own deadline always fires first. */
    private static final Duration ASYNC_SLACK = Duration.ofSeconds(5);

    private final CommandQueues queues;
    private final Set<PendingWait> pending = ConcurrentHashMap.newKeySet();

    private record PendingWait(CommandId id, CompletableFuture<OutcomeStore.Started> future) {
    }

    /**
     * Creates the responder.
     *
     * @param queues the service's command queues
     */
    public CommandResponses(CommandQueues queues) {
        this.queues = queues;
    }

    /**
     * Answers a command that was just accepted: 202, or the waited-for outcome if the caller sent
     * {@code Prefer: wait=N}.
     *
     * @param request the request
     * @param id the accepted command's ID
     * @return a {@code ResponseEntity}, or a {@code DeferredResult} of one when the request waits
     */
    public Object respond(HttpServletRequest request, CommandId id) {
        return PreferWait.parse(preferHeaders(request)).<Object>map(wait -> waitFor(id, wait, false))
            .orElseGet(() -> accepted(id));
    }

    /**
     * Answers a ramp command that was just accepted: 202, or with {@code Prefer: wait=N} the answer once the ramp
     * has <em>started</em> (STEP-9 2.9, R21): 202 with {@code status: running} and {@code Preference-Applied: wait}
     * when it is installed, or what any command's wait gives if it ends first. It never waits for the fade.
     *
     * @param request the request
     * @param id the accepted ramp command's ID
     * @return a {@code ResponseEntity}, or a {@code DeferredResult} of one when the request waits
     */
    public Object respondRamp(HttpServletRequest request, CommandId id) {
        return PreferWait.parse(preferHeaders(request))
            .<Object>map(wait -> waitFor(id, wait, true)).orElseGet(() -> accepted(id));
    }

    /**
     * Answers {@code GET /v1/commands/{id}}: the command's status, or with {@code Prefer: wait=N} the same answer
     * a command endpoint gives.
     *
     * @param request the request
     * @param status the command's current status
     * @return a {@code ResponseEntity}, or a {@code DeferredResult} of one when the request waits
     */
    public Object lookup(HttpServletRequest request, CommandStatus status) {
        return PreferWait.parse(preferHeaders(request))
            .<Object>map(wait -> waitFor(status.commandId(), wait, false))
            .orElseGet(() -> ResponseEntity.ok(EventCodec.CommandWire.of(status)));
    }

    /**
     * Answers with 202 and the command's real status right now.
     *
     * @param id the accepted command's ID
     * @return 202 with {@code Location} and {@code {"commandId","status"}}
     */
    public ResponseEntity<AcceptedBody> accepted(CommandId id) {
        return accepted(queues.status(id).orElseThrow(CommandResponses::unknownCommand));
    }

    /**
     * Answers with 202 and a given status.
     *
     * @param status the command's status
     * @return 202 with {@code Location} and {@code {"commandId","status"}}
     */
    public ResponseEntity<AcceptedBody> accepted(CommandStatus status) {
        EventCodec.CommandWire wire = EventCodec.CommandWire.of(status);
        return ResponseEntity.status(HttpStatus.ACCEPTED).location(URI.create(COMMANDS + wire.commandId()))
            .body(new AcceptedBody(wire.commandId(), wire.status(), wire.noop()));
    }

    /**
     * Answers {@code DELETE .../ramp} (STEP-9 2.9): 200 with the cancelled ramp command's outcome, 404
     * {@code not-found} with {@code reason: no-ramp} when there is no ramp, or 409 {@code conflict} with
     * {@code reason: ramp-ending} when the ramp is past its commit point and can no longer be cancelled.
     *
     * @param result what the cancel did
     * @return the response
     */
    public ResponseEntity<?> cancellation(RampCommands.Cancellation result) {
        return switch (result) {
            case RampCommands.Cancellation.Cancelled cancelled ->
                ResponseEntity.ok(EventCodec.CommandWire.of(cancelled.status()));
            case RampCommands.Cancellation.NoRamp _ -> ProblemResponses.entity(new Problem(ProblemType.NOT_FOUND,
                "No ramp", "There is no ramp on this resource, or none with that rampKey",
                Map.of("reason", "no-ramp")));
            case RampCommands.Cancellation.Ending _ -> ProblemResponses.entity(new Problem(ProblemType.CONFLICT,
                "Ramp ending", "The ramp is already ending and can no longer be cancelled",
                Map.of("reason", "ramp-ending")));
        };
    }

    /**
     * Completes every request still waiting, with its command's latest status. Shutdown calls it after the queues
     * have recorded what became of each command, so graceful shutdown has no async request left to wait for.
     */
    public void completeAll() {
        for (PendingWait wait : pending) {
            queues.status(wait.id()).ifPresentOrElse(
                status -> wait.future().complete(new OutcomeStore.Started(status, false)),
                () -> wait.future().completeExceptionally(unknownCommand()));
        }
    }

    /**
     * Counts the requests now waiting for a command's outcome.
     *
     * @return the number of waits in flight
     */
    public int pendingWaits() {
        return pending.size();
    }

    private Object waitFor(CommandId id, Duration wait, boolean untilStarted) {
        OutcomeStore outcomes = queues.outcomes();
        CompletableFuture<OutcomeStore.Started> future = untilStarted ? outcomes.awaitStarted(id, wait)
            : outcomes.await(id, wait).thenApply(status -> new OutcomeStore.Started(status, false));
        if (future.isDone()) {
            return answer(id, future);
        }
        PendingWait waiting = new PendingWait(id, future);
        pending.add(waiting);
        DeferredResult<Object> deferred = new DeferredResult<>(wait.plus(ASYNC_SLACK).toMillis(),
            () -> timedOut(id, waiting));
        future.whenComplete((status, failure) -> {
            pending.remove(waiting);
            deferred.setResult(answer(id, future));
        });
        return deferred;
    }

    /** The wait outlived even its slack: answer "the wait ran out" rather than let the container call it a shutdown. */
    private Object timedOut(CommandId id, PendingWait waiting) {
        pending.remove(waiting);
        return queues.status(id).<ResponseEntity<?>>map(status -> accepted(status))
            .orElseGet(() -> ProblemResponses.entity(unknownCommand().problem()));
    }

    /** Turns a finished wait into the response the table above gives; an unknown command is a thrown 404. */
    private Object answer(CommandId original, CompletableFuture<OutcomeStore.Started> future) {
        try {
            return respondTo(original, future.join());
        } catch (CompletionException failure) {
            return failure.getCause() instanceof CommandRejectedException rejected
                ? ProblemResponses.entity(rejected.problem())
                : ProblemResponses.entity(ProblemResponses.internal());
        }
    }

    private ResponseEntity<?> respondTo(CommandId original, OutcomeStore.Started ended) {
        CommandStatus awaited = ended.status();
        if (!awaited.terminal()) {
            return ended.installed() ? started(accepted(awaited)) : accepted(awaited);
        }
        EventCodec.CommandWire survivor = EventCodec.CommandWire.of(awaited);
        Optional<CommandStatus> superseded = queues.outcomes().find(original)
            .filter(own -> own.outcome() instanceof Outcome.Superseded);
        if (superseded.isPresent()) {
            return applied(EventCodec.CommandWire.of(superseded.get()).withFinalStatus(survivor.status()));
        }
        Outcome outcome = awaited.outcome();
        if (outcome instanceof Outcome.Failed failed) {
            return applied(failed.problem());
        }
        if (outcome instanceof Outcome.DroppedStale) {
            return applied(new Problem(ProblemType.STALE, "Stale",
                "The command waited too long to start and was dropped", Map.of()));
        }
        if (outcome instanceof Outcome.Abandoned) {
            return applied(new Problem(ProblemType.SHUTTING_DOWN, "Shutting down",
                "The service stopped while the command was running, so it may or may not have been applied",
                Map.of()));
        }
        return applied(survivor);
    }

    private static ResponseEntity<AcceptedBody> started(ResponseEntity<AcceptedBody> accepted) {
        return ResponseEntity.status(HttpStatus.ACCEPTED).headers(accepted.getHeaders())
            .header(PREFERENCE_APPLIED, WAIT).body(accepted.getBody());
    }

    private static ResponseEntity<Object> applied(Problem problem) {
        return ResponseEntity.status(problem.status()).headers(headers -> {
            headers.putAll(ProblemResponses.headers(problem.type()));
            headers.set(PREFERENCE_APPLIED, WAIT);
        }).body(EventCodec.ProblemWire.of(problem));
    }

    private static ResponseEntity<EventCodec.CommandWire> applied(EventCodec.CommandWire body) {
        return ResponseEntity.ok().header(PREFERENCE_APPLIED, WAIT).body(body);
    }

    private static CommandRejectedException unknownCommand() {
        return new CommandRejectedException(new Problem(ProblemType.NOT_FOUND, "Unknown command",
            "No such command, or it has expired", Map.of()));
    }

    private static List<String> preferHeaders(HttpServletRequest request) {
        return Collections.list(request.getHeaders("Prefer"));
    }
}
