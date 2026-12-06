package org.gregochr.home.platform.web.endpoint;

import java.util.List;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/commands/{id}} and {@code GET /v1/commands}: where a command is, and the buffer of recent
 * outcomes. The listing is for admin screens and debugging, never a source of state.
 */
@RestController
public class CommandController {

    /** What {@code limit} defaults to. */
    public static final int DEFAULT_LIMIT = 50;

    /** The most a listing returns, whatever {@code limit} asks for. */
    public static final int MAX_LIMIT = 200;

    private final CommandQueues queues;
    private final CommandResponses responses;

    /**
     * The body of {@code GET /v1/commands}.
     *
     * @param commands the recent outcomes, newest first
     */
    public record ListBody(List<EventCodec.CommandWire> commands) {
    }

    /**
     * Creates the controller.
     *
     * @param queues the service's command queues
     * @param responses builds the answers, including a wait
     */
    public CommandController(CommandQueues queues, CommandResponses responses) {
        this.queues = queues;
        this.responses = responses;
    }

    /**
     * Reports a command. It honours {@code Prefer: wait} exactly as a command endpoint does.
     *
     * @param id the command's ID, as handed out in a 202
     * @param request the request
     * @return the status, or the waited-for answer
     * @throws CommandRejectedException {@code not-found} for an unknown, expired or malformed ID
     */
    @GetMapping("/v1/commands/{id}")
    public Object command(@PathVariable String id, HttpServletRequest request) {
        CommandStatus status = CommandId.parse(id).flatMap(queues::status).orElseThrow(CommandController::notFound);
        return responses.lookup(request, status);
    }

    /**
     * Lists recent final outcomes, newest first.
     *
     * @param resource only commands on this resource path, such as {@code rooms/lounge}
     * @param client only commands from this {@code X-Client-Id}
     * @param limit how many to return: 50 by default, at most 200
     * @return the outcomes
     * @throws CommandRejectedException {@code invalid-request} if {@code limit} is under 1
     */
    @GetMapping("/v1/commands")
    public ListBody list(@RequestParam(required = false) String resource,
            @RequestParam(required = false) String client, @RequestParam(required = false) Integer limit) {
        int wanted = limit == null ? DEFAULT_LIMIT : limit;
        if (wanted < 1) {
            throw new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request",
                "limit must be at least 1", Map.of()));
        }
        List<OutcomeStore.Listed> listed = queues.outcomes().recent(resource, client, Math.min(wanted, MAX_LIMIT));
        return new ListBody(listed.stream()
            .map(entry -> EventCodec.CommandWire.of(entry.status()).withResource(entry.resource().path()))
            .toList());
    }

    private static CommandRejectedException notFound() {
        return new CommandRejectedException(new Problem(ProblemType.NOT_FOUND, "Unknown command",
            "No such command, or it has expired", Map.of()));
    }
}
