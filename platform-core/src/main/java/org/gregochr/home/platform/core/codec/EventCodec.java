package org.gregochr.home.platform.core.codec;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

import com.fasterxml.jackson.annotation.JsonAnyGetter;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.SnapshotData;
import tools.jackson.databind.json.JsonMapper;

/**
 * Turns an {@link Event} into the JSON that goes on the wire, so the shapes are defined, and tested, in one place
 * (docs/PLAN.md section 3.4).
 *
 * <ul>
 *   <li><strong>Envelope:</strong> {@code type, service, resource, seq, epoch, ts, data}, in that order.
 *       {@code resource} is left out of a snapshot. {@code ts} is ISO-8601 UTC with milliseconds.
 *   <li><strong>snapshot data:</strong> {@code {"resources":{"rooms/lounge":<state>,...}}}
 *   <li><strong>state data:</strong> {@code {"reported":...,"desired":{...}|null,"pendingCommandId":"..."|null}}
 *   <li><strong>command data:</strong> {@code {"commandId","command","status","intoCommandId"?,"noop"?,
 *       "problem"?,"clientId"?,"enqueuedAt"?,"startedAt"?,"finishedAt"?}}; the times are formatted like {@code ts}
 *   <li><strong>occurrence data:</strong> whatever the service put in the event.
 * </ul>
 *
 * <p>The schema these shapes must satisfy is {@code schema/event-envelope.schema.json} on the classpath.
 */
public final class EventCodec {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter
        .ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
        .withZone(ZoneOffset.UTC);

    private final JsonMapper mapper;

    /**
     * Creates a codec over a mapper. Nothing in the mapper's configuration changes the wire shapes, because the
     * shapes are fixed by annotations on the wire types.
     *
     * @param mapper the Jackson 3 mapper to write with
     */
    public EventCodec(JsonMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    /**
     * Creates a codec over a default mapper, for callers that have no mapper of their own.
     *
     * @return the codec
     */
    public static EventCodec withDefaultMapper() {
        return new EventCodec(JsonMapper.builder().build());
    }

    /**
     * Writes an event as one line of JSON, the envelope with its data.
     *
     * @param event the event
     * @return the JSON text
     */
    public String encode(Event event) {
        EnvelopeWire envelope = new EnvelopeWire(event.type().wire(), event.service().value(), event.resource(),
            event.seq(), event.epoch(), TIMESTAMP.format(event.ts()), wire(event.data()));
        return mapper.writeValueAsString(envelope);
    }

    private static Object wire(Object data) {
        return switch (data) {
            case SnapshotData snapshot -> new SnapshotWire(stateWires(snapshot.resources()));
            case ResourceState state -> StateWire.of(state);
            case CommandEventData command -> CommandWire.of(command);
            default -> data;
        };
    }

    private static Map<String, StateWire> stateWires(Map<String, ResourceState> resources) {
        Map<String, StateWire> wires = new LinkedHashMap<>();
        resources.forEach((path, state) -> wires.put(path, StateWire.of(state)));
        return wires;
    }

    private static String format(Instant instant) {
        return instant == null ? null : TIMESTAMP.format(instant);
    }

    @JsonPropertyOrder({"type", "service", "resource", "seq", "epoch", "ts", "data"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record EnvelopeWire(String type, String service, String resource, long seq, String epoch, String ts,
            Object data) {
    }

    private record SnapshotWire(Map<String, StateWire> resources) {
    }

    /**
     * The wire shape of one resource's state. HTTP responses use it too, so {@code GET /v1/state} and a
     * {@code state} event can never drift apart.
     *
     * @param reported what the device last reported
     * @param desired the optimistic intent per command family, or null
     * @param pendingCommandId the newest queued or running command, or null
     */
    @JsonPropertyOrder({"reported", "desired", "pendingCommandId"})
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record StateWire(Object reported, Map<String, Object> desired, String pendingCommandId) {

        /**
         * Describes a resource's state.
         *
         * @param state the state
         * @return its wire shape
         */
        public static StateWire of(ResourceState state) {
            return new StateWire(state.reported(), state.desired(), state.pendingCommandId());
        }
    }

    /**
     * The wire shape of a command: the {@code data} of a {@code command} event, and the body of
     * {@code GET /v1/commands/{id}} and its listing. A command that is still queued or running has the status
     * {@code queued} or {@code running}; a final one has an outcome's status. The last two members never appear in
     * an event: {@code finalStatus} is the survivor's end of a wait on a superseded command, and {@code resource}
     * names the resource in a listing.
     *
     * @param commandId the command's ID
     * @param command the command's name
     * @param status {@code queued}, {@code running} or an outcome
     * @param intoCommandId the surviving command, for {@code superseded} and {@code merged}
     * @param noop true when a pair of commands cancelled out
     * @param problem why the command failed
     * @param clientId the caller's {@code X-Client-Id}
     * @param enqueuedAt when the command was accepted
     * @param startedAt when it started running
     * @param finishedAt when it ended
     * @param finalStatus the survivor's final status, for a wait on a superseded command
     * @param resource the resource path, in a listing
     */
    @JsonPropertyOrder({"commandId", "command", "status", "intoCommandId", "noop", "problem", "clientId",
        "enqueuedAt", "startedAt", "finishedAt", "finalStatus", "resource"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CommandWire(String commandId, String command, String status, String intoCommandId, Boolean noop,
            ProblemWire problem, String clientId, String enqueuedAt, String startedAt, String finishedAt,
            String finalStatus, String resource) {

        /**
         * Describes a command's final outcome, as a {@code command} event carries it.
         *
         * @param command the event data
         * @return its wire shape
         */
        public static CommandWire of(CommandEventData command) {
            Problem problem = command.problem();
            return new CommandWire(command.commandId(), command.command(), command.status().wire(),
                command.intoCommandId(), command.noop(), problem == null ? null : ProblemWire.of(problem),
                command.clientId(), format(command.enqueuedAt()), format(command.startedAt()),
                format(command.finishedAt()), null, null);
        }

        /**
         * Describes where a command is: queued, running, or finished.
         *
         * @param status the command's status
         * @return its wire shape
         */
        public static CommandWire of(CommandStatus status) {
            return switch (status.phase()) {
                case QUEUED -> live(status, "queued");
                case RUNNING -> live(status, "running");
                case FINAL -> of(status.outcome().event(status.commandId(), status.command())
                    .withCaller(status.clientId(), status.enqueuedAt(), status.startedAt(), status.finishedAt()));
            };
        }

        private static CommandWire live(CommandStatus status, String name) {
            return new CommandWire(status.commandId().toString(), status.command(), name, null, null, null,
                status.clientId(), format(status.enqueuedAt()), format(status.startedAt()),
                format(status.finishedAt()), null, null);
        }

        /**
         * Returns this shape with the survivor's final status set.
         *
         * @param survivorStatus the status wire name of the command that replaced this one
         * @return the new shape
         */
        public CommandWire withFinalStatus(String survivorStatus) {
            return new CommandWire(commandId, command, status, intoCommandId, noop, problem, clientId, enqueuedAt,
                startedAt, finishedAt, survivorStatus, resource);
        }

        /**
         * Returns this shape with the resource set.
         *
         * @param path the resource path, such as {@code rooms/lounge}
         * @return the new shape
         */
        public CommandWire withResource(String path) {
            return new CommandWire(commandId, command, status, intoCommandId, noop, problem, clientId, enqueuedAt,
                startedAt, finishedAt, finalStatus, path);
        }
    }

    /**
     * The wire shape of a problem: RFC 9457 members, then the extensions flattened.
     *
     * @param type the {@code type} URI
     * @param title the short summary
     * @param status the HTTP status
     * @param detail what happened, or null
     * @param extensions extra members
     */
    @JsonPropertyOrder({"type", "title", "status", "detail"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ProblemWire(String type, String title, int status, String detail,
            @JsonAnyGetter Map<String, String> extensions) {

        /**
         * Describes a problem.
         *
         * @param problem the problem
         * @return its wire shape
         */
        public static ProblemWire of(Problem problem) {
            return new ProblemWire(problem.typeUri(), problem.title(), problem.status(), problem.detail(),
                problem.extensions());
        }
    }
}
