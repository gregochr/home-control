package org.gregochr.home.platform.core.codec;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.RampState;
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
            .isEqualTo("{\"reported\":null,\"desired\":null,\"pendingCommandId\":null,\"ramp\":null}");
        ResourceState state = new ResourceState(Map.of("on", true), Map.of("power", "on"), "c1", null);
        assertThat(json(EventCodec.StateWire.of(state)))
            .isEqualTo("{\"reported\":{\"on\":true},\"desired\":{\"power\":\"on\"},\"pendingCommandId\":\"c1\","
                + "\"ramp\":null}");
    }

    @Test
    void aCancelledCommandCarriesItsReasonAndTheCommandThatCancelledItBesideIntoCommandId() {
        CommandStatus overridden = status(CommandStatus.Phase.FINAL,
            new Outcome.Cancelled(CancelReason.OVERRIDDEN, SURVIVOR), STARTED, FINISHED);
        assertThat(json(EventCodec.CommandWire.of(overridden))).isEqualTo(PREFIX
            + "\"status\":\"cancelled\",\"cancelReason\":\"overridden\","
            + "\"byCommandId\":\"00000000-0000-0000-0000-000000000002\",\"clientId\":\"deck\","
            + "\"enqueuedAt\":\"2026-12-05T10:00:00.000Z\",\"startedAt\":\"2026-12-05T10:00:01.500Z\","
            + "\"finishedAt\":\"2026-12-05T10:00:02.000Z\"}");
    }

    @Test
    void aCancelledCommandNoOtherCommandCausedHasNoByCommandId() {
        CommandStatus deleted = status(CommandStatus.Phase.FINAL, new Outcome.Cancelled(CancelReason.DELETED, null),
            STARTED, FINISHED);
        assertThat(json(EventCodec.CommandWire.of(deleted)))
            .contains("\"status\":\"cancelled\",\"cancelReason\":\"deleted\",\"clientId\"")
            .doesNotContain("byCommandId");
    }

    @Test
    void everyOtherOutcomeLeavesTheCancelMembersOut() {
        assertThat(json(EventCodec.CommandWire.of(status(CommandStatus.Phase.FINAL, new Outcome.Superseded(SURVIVOR),
            null, FINISHED)))).doesNotContain("cancelReason").doesNotContain("byCommandId");
    }

    @Test
    void theFinalStatusAndTheResourceKeepTheCancelMembers() {
        CommandStatus replaced = status(CommandStatus.Phase.FINAL,
            new Outcome.Cancelled(CancelReason.REPLACED, SURVIVOR), STARTED, FINISHED);
        assertThat(json(EventCodec.CommandWire.of(replaced).withFinalStatus("cancelled").withResource("rooms/lounge")))
            .contains("\"cancelReason\":\"replaced\"").contains("\"byCommandId\":")
            .endsWith("\"finalStatus\":\"cancelled\",\"resource\":\"rooms/lounge\"}");
    }

    @Test
    void aStateWithARampSpellsOutEveryMemberOfIt() {
        RampState ramp = new RampState(ID.toString(), "dusk-1", "cubic", new BigDecimal("60.00"),
            new BigDecimal("0.00"), 222, 500, 2_100_000L, Instant.parse("2026-12-14T22:00:00Z"),
            Instant.parse("2026-12-14T22:35:00.250Z"), true,
            RampState.Phase.RUNNING, 2, new RampState.LastProblem("urn:home-control:problem:device-timeout",
                "ramp/end"));
        assertThat(json(EventCodec.StateWire.of(new ResourceState(null, null, null, ramp)))).isEqualTo(
            "{\"reported\":null,\"desired\":null,\"pendingCommandId\":null,\"ramp\":{"
                + "\"commandId\":\"00000000-0000-0000-0000-000000000001\",\"rampKey\":\"dusk-1\","
                + "\"curve\":\"cubic\",\"from\":60.00,\"to\":0.00,\"mirekFrom\":222,\"mirekTo\":500,"
                + "\"durationMs\":2100000,\"startAt\":\"2026-12-14T22:00:00.000Z\","
                + "\"endAt\":\"2026-12-14T22:35:00.250Z\",\"thenOff\":true,\"state\":\"running\","
                + "\"failures\":2,\"lastProblem\":{\"type\":\"urn:home-control:problem:device-timeout\","
                + "\"failedStep\":\"ramp/end\"}}}");
    }

    @Test
    void aValueWithAnExponentIsWrittenAsAPlainNumber() {
        EventCodec.RampWire wire = new EventCodec.RampWire("c", "k", "linear", new BigDecimal("6E+1"),
            new BigDecimal("1E-7"), null, null, 1L, "2026-12-14T22:00:00.000Z", "2026-12-14T22:00:00.001Z", false,
            "running", 0, null);
        assertThat(json(wire)).contains("\"from\":60,\"to\":0.0000001,");
        assertThat(json(new EventCodec.RampWire("c", "k", "linear", new BigDecimal("60.00"), new BigDecimal("0.50"),
            null, null, 1L, "a", "b", false, "running", 0, null))).contains("\"from\":60.00,\"to\":0.50,");
    }

    @Test
    void aRampWithNoMirekAndNoProblemSpellsOutItsNulls() {
        RampState ramp = new RampState(ID.toString(), "k", "wake", new BigDecimal(10),
            new BigDecimal(60), null, null, 1_800_000L, Instant.parse("2026-12-14T07:00:00Z"),
            Instant.parse("2026-12-14T07:30:00Z"), false,
            RampState.Phase.SCHEDULED, 0, null);
        assertThat(json(EventCodec.StateWire.of(new ResourceState(null, null, null, ramp))))
            .contains("\"from\":10,\"to\":60,\"mirekFrom\":null,\"mirekTo\":null,")
            .contains("\"state\":\"scheduled\",\"failures\":0,\"lastProblem\":null}}");
    }
}
