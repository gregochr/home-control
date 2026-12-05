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
            case ResourceState state -> stateWire(state);
            case CommandEventData command -> commandWire(command);
            default -> data;
        };
    }

    private static Map<String, StateWire> stateWires(Map<String, ResourceState> resources) {
        Map<String, StateWire> wires = new LinkedHashMap<>();
        resources.forEach((path, state) -> wires.put(path, stateWire(state)));
        return wires;
    }

    private static StateWire stateWire(ResourceState state) {
        return new StateWire(state.reported(), state.desired(), state.pendingCommandId());
    }

    private static CommandWire commandWire(CommandEventData command) {
        Problem problem = command.problem();
        ProblemWire problemWire = problem == null ? null : new ProblemWire(problem.typeUri(), problem.title(),
            problem.status(), problem.detail(), problem.extensions());
        return new CommandWire(command.commandId(), command.command(), command.status().wire(),
            command.intoCommandId(), command.noop(), problemWire, command.clientId(),
            format(command.enqueuedAt()), format(command.startedAt()), format(command.finishedAt()));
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

    @JsonPropertyOrder({"reported", "desired", "pendingCommandId"})
    @JsonInclude(JsonInclude.Include.ALWAYS)
    private record StateWire(Object reported, Map<String, Object> desired, String pendingCommandId) {
    }

    @JsonPropertyOrder({"commandId", "command", "status", "intoCommandId", "noop", "problem", "clientId",
        "enqueuedAt", "startedAt", "finishedAt"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record CommandWire(String commandId, String command, String status, String intoCommandId, Boolean noop,
            ProblemWire problem, String clientId, String enqueuedAt, String startedAt, String finishedAt) {
    }

    @JsonPropertyOrder({"type", "title", "status", "detail"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private record ProblemWire(String type, String title, int status, String detail,
            @JsonAnyGetter Map<String, String> extensions) {
    }
}
