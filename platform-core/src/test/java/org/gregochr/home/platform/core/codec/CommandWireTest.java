package org.gregochr.home.platform.core.codec;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.ResourceState;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** The wire shapes that HTTP responses share with events. */
class CommandWireTest {

    private static final CommandId ID = new CommandId(new UUID(0, 1));
    private static final CommandId SURVIVOR = new CommandId(new UUID(0, 2));
    private static final Instant ENQUEUED = Instant.parse("2026-12-05T10:00:00Z");
    private static final Instant STARTED = Instant.parse("2026-12-05T10:00:01.5Z");
    private static final Instant FINISHED = Instant.parse("2026-12-05T10:00:02Z");
    private static final String PREFIX = "{\"commandId\":\"00000000-0000-0000-0000-000000000001\","
        + "\"command\":\"on\",";

    private final JsonMapper mapper = JsonMapper.builder().build();

    private String json(Object value) {
        return mapper.writeValueAsString(value);
    }

    private static CommandStatus status(CommandStatus.Phase phase, Outcome outcome, Instant started,
            Instant finished) {
        return new CommandStatus(ID, "on", phase, outcome, "deck", ENQUEUED, started, finished);
    }

    @Test
    void aQueuedCommandHasOnlyItsCallerAndTheTimeItWasAccepted() {
        assertThat(json(EventCodec.CommandWire.of(status(CommandStatus.Phase.QUEUED, null, null, null))))
            .isEqualTo(PREFIX + "\"status\":\"queued\",\"clientId\":\"deck\","
                + "\"enqueuedAt\":\"2026-12-05T10:00:00.000Z\"}");
    }

    @Test
    void aRunningCommandAddsWhenItStarted() {
        assertThat(json(EventCodec.CommandWire.of(status(CommandStatus.Phase.RUNNING, null, STARTED, null))))
            .isEqualTo(PREFIX + "\"status\":\"running\",\"clientId\":\"deck\","
                + "\"enqueuedAt\":\"2026-12-05T10:00:00.000Z\",\"startedAt\":\"2026-12-05T10:00:01.500Z\"}");
    }

    @Test
    void aFinalCommandHasTheOutcomeAsAnEventCarriesIt() {
        CommandStatus succeeded = status(CommandStatus.Phase.FINAL, new Outcome.Succeeded(true, null), STARTED,
            FINISHED);
        assertThat(json(EventCodec.CommandWire.of(succeeded))).isEqualTo(PREFIX
            + "\"status\":\"succeeded\",\"noop\":true,\"clientId\":\"deck\","
            + "\"enqueuedAt\":\"2026-12-05T10:00:00.000Z\",\"startedAt\":\"2026-12-05T10:00:01.500Z\","
            + "\"finishedAt\":\"2026-12-05T10:00:02.000Z\"}");
        CommandStatus superseded = status(CommandStatus.Phase.FINAL, new Outcome.Superseded(SURVIVOR), null,
            FINISHED);
        assertThat(json(EventCodec.CommandWire.of(superseded))).contains("\"status\":\"superseded\","
            + "\"intoCommandId\":\"00000000-0000-0000-0000-000000000002\"");
    }

    @Test
    void theFinalStatusAndTheResourceAreAddedAfterTheTimes() {
        CommandStatus superseded = status(CommandStatus.Phase.FINAL, new Outcome.Superseded(SURVIVOR), null,
            FINISHED);
        assertThat(json(EventCodec.CommandWire.of(superseded).withFinalStatus("succeeded")
            .withResource("rooms/lounge"))).endsWith("\"finishedAt\":\"2026-12-05T10:00:02.000Z\","
            + "\"finalStatus\":\"succeeded\",\"resource\":\"rooms/lounge\"}");
    }

    @Test
    void aFailedCommandCarriesItsProblem() {
        Problem problem = new Problem(ProblemType.DEVICE_ERROR, "Device error", "It refused",
            Map.of("failedStep", "group"));
        assertThat(json(EventCodec.CommandWire.of(status(CommandStatus.Phase.FINAL, new Outcome.Failed(problem),
            STARTED, FINISHED)))).contains("\"problem\":{\"type\":\"urn:home-control:problem:device-error\","
            + "\"title\":\"Device error\",\"status\":502,\"detail\":\"It refused\",\"failedStep\":\"group\"}");
    }

    @Test
    void aStateWireSpellsOutItsNulls() {
        assertThat(json(EventCodec.StateWire.of(ResourceState.EMPTY)))
            .isEqualTo("{\"reported\":null,\"desired\":null,\"pendingCommandId\":null}");
        assertThat(json(EventCodec.StateWire.of(new ResourceState(Map.of("on", true), Map.of("power", "on"), "c1"))))
            .isEqualTo("{\"reported\":{\"on\":true},\"desired\":{\"power\":\"on\"},\"pendingCommandId\":\"c1\"}");
    }
}
