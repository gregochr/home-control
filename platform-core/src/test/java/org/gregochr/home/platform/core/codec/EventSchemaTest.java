package org.gregochr.home.platform.core.codec;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.RampState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.SnapshotData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** Validates what the codec writes, and some things it must never write, against the committed schema. */
class EventSchemaTest {

    private static final String EPOCH = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";
    private static final String STATE_JSON = "{\"type\":\"state\",\"service\":\"hue\",\"resource\":\"rooms/lounge\","
        + "\"seq\":8,\"epoch\":\"" + EPOCH + "\",\"ts\":\"2026-12-05T10:00:00.123Z\","
        + "\"data\":{\"reported\":{\"on\":true},\"desired\":null,\"pendingCommandId\":null,\"ramp\":null}}";

    private static Schema schema;
    private final EventCodec codec = EventCodec.withDefaultMapper();
    private final JsonMapper mapper = JsonMapper.builder().build();

    @BeforeAll
    static void loadSchema() throws IOException {
        try (InputStream in = EventSchemaTest.class.getResourceAsStream("/schema/event-envelope.schema.json")) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(in, InputFormat.JSON);
        }
    }

    private List<Error> validate(String json) {
        return schema.validate(mapper.readTree(json));
    }

    private static Event event(EventType type, String resource, Object data) {
        return new Event(type, ResourceKey.of("hue"), resource, 7, EPOCH, Instant.parse("2026-12-05T10:00:00.123Z"),
            data);
    }

    @Test
    void theGoldenStateEventIsValid() {
        assertThat(validate(STATE_JSON)).isEmpty();
    }

    @Test
    void aSnapshotFromTheCodecIsValid() {
        SnapshotData data = new SnapshotData(Map.of(
            "rooms/lounge", new ResourceState(Map.of("on", true), Map.of("power", true), "c1", null),
            "rooms/kitchen", ResourceState.EMPTY));
        assertThat(validate(codec.encode(event(EventType.SNAPSHOT, null, data)))).isEmpty();
    }

    @Test
    void anEmptySnapshotIsValid() {
        assertThat(validate(codec.encode(event(EventType.SNAPSHOT, null, new SnapshotData(Map.of()))))).isEmpty();
    }

    @Test
    void aStateEventFromTheCodecIsValid() {
        assertThat(validate(codec.encode(event(EventType.STATE, "zones/cinema",
            new ResourceState("on", Map.of("power", false), "c1", null))))).isEmpty();
    }

    @Test
    void everyCommandOutcomeFromTheCodecIsValid() {
        Problem problem = new Problem(ProblemType.RATE_LIMITED, "Rate limited", "Bridge said 429",
            Map.of("retryAfter", "2"));
        for (CommandEventStatus status : CommandEventStatus.values()) {
            CommandEventData data = status == CommandEventStatus.CANCELLED
                ? CommandEventData.cancelled("c1", "ramp", CancelReason.OVERRIDDEN, "c2")
                : new CommandEventData("c1", "on", status, "c2", true, problem);
            assertThat(validate(codec.encode(event(EventType.COMMAND, "rooms/lounge", data))))
                .as(status.name()).isEmpty();
        }
        CommandEventData minimal = new CommandEventData("c1", "on", CommandEventStatus.SUCCEEDED, null, null, null);
        assertThat(validate(codec.encode(event(EventType.COMMAND, "rooms/lounge", minimal)))).isEmpty();
    }

    @Test
    void anOccurrenceFromTheCodecIsValid() {
        assertThat(validate(codec.encode(event(EventType.OCCURRENCE, "doorbells/front", Map.of("kind", "ring")))))
            .isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"type", "service", "seq", "epoch", "ts", "data"})
    void anEventMissingARequiredFieldFails(String field) {
        var node = mapper.readTree(STATE_JSON);
        ((tools.jackson.databind.node.ObjectNode) node).remove(field);
        assertThat(schema.validate(node)).isNotEmpty();
    }

    @Test
    void theReservedMembersOnlineAndGoneAreValidWhenTheyHaveTheirMeaning() {
        assertThat(validate(STATE_JSON.replace("{\"on\":true}", "{\"online\":true}"))).isEmpty();
        assertThat(validate(STATE_JSON.replace("{\"on\":true}", "{\"online\":false,\"gone\":true}"))).isEmpty();
        assertThat(validate(codec.encode(event(EventType.STATE, "rooms/lounge",
            new ResourceState(GoneState.of("abc"), null, null, null))))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"online\":\"yes\"}", "{\"online\":null}", "{\"online\":1}",
        "{\"online\":false,\"gone\":false}", "{\"online\":false,\"gone\":\"true\"}"})
    void aReservedMemberWithTheWrongTypeOrValueFails(String reported) {
        assertThat(validate(STATE_JSON.replace("{\"on\":true}", reported))).isNotEmpty();
    }

    @Test
    void aStateEventWithoutAResourceFails() {
        assertThat(validate(STATE_JSON.replace("\"resource\":\"rooms/lounge\",", ""))).isNotEmpty();
    }

    @Test
    void aSnapshotWithAResourceFails() {
        String snapshot = "{\"type\":\"snapshot\",\"service\":\"hue\",\"resource\":\"rooms/lounge\",\"seq\":1,"
            + "\"epoch\":\"" + EPOCH + "\",\"ts\":\"2026-12-05T10:00:00.123Z\",\"data\":{\"resources\":{}}}";
        assertThat(validate(snapshot)).isNotEmpty();
        assertThat(validate(snapshot.replace("\"resource\":\"rooms/lounge\",", ""))).isEmpty();
    }

    @Test
    void anUnknownTypeFails() {
        assertThat(validate(STATE_JSON.replace("\"type\":\"state\"", "\"type\":\"delta\""))).isNotEmpty();
    }

    @Test
    void aStateWithAMissingPartFails() {
        assertThat(validate(STATE_JSON.replace(",\"pendingCommandId\":null", ""))).isNotEmpty();
        assertThat(validate(STATE_JSON.replace(",\"ramp\":null", ""))).isNotEmpty();
        assertThat(validate(STATE_JSON.replace("\"reported\":{\"on\":true},", ""))).isNotEmpty();
    }

    @Test
    void aStateWithAnExtraMemberFails() {
        assertThat(validate(STATE_JSON.replace("\"desired\":null", "\"desired\":null,\"extra\":1"))).isNotEmpty();
    }

    @Test
    void aSnapshotWhoseStateIsMalformedFails() {
        String snapshot = "{\"type\":\"snapshot\",\"service\":\"hue\",\"seq\":1,\"epoch\":\"" + EPOCH
            + "\",\"ts\":\"2026-12-05T10:00:00.123Z\",\"data\":{\"resources\":{\"rooms/lounge\":{\"reported\":1}}}}";
        assertThat(validate(snapshot)).isNotEmpty();
    }

    @Test
    void aSnapshotKeyedByAnInvalidPathFails() {
        String snapshot = "{\"type\":\"snapshot\",\"service\":\"hue\",\"seq\":1,\"epoch\":\"" + EPOCH
            + "\",\"ts\":\"2026-12-05T10:00:00.123Z\",\"data\":{\"resources\":{\"Lounge\":"
            + "{\"reported\":null,\"desired\":null,\"pendingCommandId\":null,\"ramp\":null}}}}";
        assertThat(validate(snapshot)).isNotEmpty();
    }

    @Test
    void aCommandMissingItsIdFails() {
        String command = "{\"type\":\"command\",\"service\":\"hue\",\"resource\":\"rooms/lounge\",\"seq\":1,"
            + "\"epoch\":\"" + EPOCH + "\",\"ts\":\"2026-12-05T10:00:00.123Z\","
            + "\"data\":{\"command\":\"on\",\"status\":\"succeeded\"}}";
        assertThat(validate(command)).isNotEmpty();
        assertThat(validate(command.replace("\"command\":\"on\"", "\"commandId\":\"c1\",\"command\":\"on\"")))
            .isEmpty();
    }

    @Test
    void aProblemWithAnOutOfRangeStatusOrForeignTypeFails() {
        String command = "{\"type\":\"command\",\"service\":\"hue\",\"resource\":\"rooms/lounge\",\"seq\":1,"
            + "\"epoch\":\"" + EPOCH + "\",\"ts\":\"2026-12-05T10:00:00.123Z\",\"data\":{\"commandId\":\"c1\","
            + "\"command\":\"on\",\"status\":\"failed\",\"problem\":{\"type\":\"urn:home-control:problem:internal\","
            + "\"title\":\"Internal\",\"status\":500}}}";
        assertThat(validate(command)).isEmpty();
        assertThat(validate(command.replace("\"status\":500", "\"status\":200"))).isNotEmpty();
        assertThat(validate(command.replace("urn:home-control:problem:internal", "https://example.com/x")))
            .isNotEmpty();
    }

    @Test
    void aTimestampWithoutMillisecondsFails() {
        assertThat(validate(STATE_JSON.replace("10:00:00.123Z", "10:00:00Z"))).isNotEmpty();
        assertThat(validate(STATE_JSON.replace("10:00:00.123Z", "10:00:00.123+01:00"))).isNotEmpty();
    }

    @Test
    void aNegativeSeqOrABadEpochOrServiceOrResourceFails() {
        assertThat(validate(STATE_JSON.replace("\"seq\":8", "\"seq\":-1"))).isNotEmpty();
        assertThat(validate(STATE_JSON.replace(EPOCH, "not-a-uuid"))).isNotEmpty();
        assertThat(validate(STATE_JSON.replace("\"service\":\"hue\"", "\"service\":\"Hue\""))).isNotEmpty();
        assertThat(validate(STATE_JSON.replace("rooms/lounge", "lounge"))).isNotEmpty();
    }

    @Test
    void anEventWithAnUnknownTopLevelMemberFails() {
        assertThat(validate(STATE_JSON.replace("\"seq\":8,", "\"seq\":8,\"extra\":true,"))).isNotEmpty();
    }

    private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

    @Test
    void aCommandWithItsClientAndTimesIsValidAndSoIsOneWithoutThem() {
        CommandEventData full = new CommandEventData("c1", "on", CommandEventStatus.ABANDONED, null, null, null)
            .withCaller("deck", T0, T0.plusMillis(5), T0.plusSeconds(8));
        CommandEventData onlyClient = new CommandEventData("c2", "on", CommandEventStatus.DROPPED_STALE, null, null,
            null).withCaller("deck", T0, null, T0);
        CommandEventData bare = new CommandEventData("c3", "on", CommandEventStatus.SUCCEEDED, null, null, null);
        for (CommandEventData data : List.of(full, onlyClient, bare)) {
            assertThat(validate(codec.encode(event(EventType.COMMAND, "rooms/lounge", data))))
                .as(data.commandId()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"enqueuedAt", "startedAt", "finishedAt"})
    void aCommandTimeThatIsNotAMillisecondTimestampFails(String field) {
        String json = codec.encode(event(EventType.COMMAND, "rooms/lounge", new CommandEventData("c1", "on",
            CommandEventStatus.SUCCEEDED, null, null, null).withCaller("deck", T0, T0, T0)));
        assertThat(validate(json)).isEmpty();
        assertThat(validate(json.replace("\"" + field + "\":\"2026-12-05T10:00:00.000Z\"",
            "\"" + field + "\":\"2026-12-05T10:00:00Z\""))).isNotEmpty();
        assertThat(validate(json.replace("\"clientId\":\"deck\"", "\"clientId\":7"))).isNotEmpty();
    }

    @Test
    void aStatusTheClientDoesNotKnowIsStillValidForATolerantReader() {
        String json = codec.encode(event(EventType.COMMAND, "rooms/lounge",
            new CommandEventData("c1", "on", CommandEventStatus.SUCCEEDED, null, null, null)));
        assertThat(validate(json.replace("\"succeeded\"", "\"teleported\""))).isEmpty();
    }

    @Test
    void aFailedStepExtensionSitsBesideTheStandardMembers() {
        Problem problem = new Problem(ProblemType.DEVICE_ERROR, "Device error", null, Map.of("failedStep", "group"));
        CommandEventData data = new CommandEventData("c1", "play", CommandEventStatus.FAILED, null, null, problem);
        assertThat(validate(codec.encode(event(EventType.COMMAND, "rooms/lounge", data)))).isEmpty();
    }

    private static final String RAMP_JSON = "{\"commandId\":\"c1\",\"rampKey\":\"dusk-1\",\"curve\":\"cubic\","
        + "\"from\":60.0,\"to\":0,\"mirekFrom\":222,\"mirekTo\":500,\"durationMs\":2100000,"
        + "\"startAt\":\"2026-12-14T22:00:00.000Z\",\"endAt\":\"2026-12-14T22:35:00.000Z\",\"thenOff\":true,"
        + "\"state\":\"running\",\"failures\":1,\"lastProblem\":{\"type\":\"urn:home-control:problem:device-timeout\","
        + "\"failedStep\":\"ramp/end\"}}";

    private static RampState ramp() {
        return new RampState("c1", "dusk-1", "cubic", new BigDecimal("60.0"), BigDecimal.ZERO, 222, 500, 2_100_000L,
            Instant.parse("2026-12-14T22:00:00Z"), Instant.parse("2026-12-14T22:35:00Z"), true,
            RampState.Phase.RUNNING, 1, new RampState.LastProblem("urn:home-control:problem:device-timeout",
                "ramp/end"));
    }

    @Test
    void aStateWithARampFromTheCodecIsValidInAnEventAndInASnapshot() {
        ResourceState withRamp = new ResourceState(Map.of("online", true), null, null, ramp());
        assertThat(validate(codec.encode(event(EventType.STATE, "rooms/lounge", withRamp)))).isEmpty();
        assertThat(validate(codec.encode(event(EventType.SNAPSHOT, null,
            new SnapshotData(Map.of("rooms/lounge", withRamp, "rooms/den", ResourceState.EMPTY)))))).isEmpty();
    }

    @Test
    void aRampWithNoMirekAndNoProblemFromTheCodecIsValid() {
        RampState bare = new RampState("c1", "k", "wake", BigDecimal.TEN, new BigDecimal(60), null, null, 1000L,
            T0, T0.plusSeconds(1), false, RampState.Phase.SCHEDULED, 0, null);
        assertThat(validate(codec.encode(event(EventType.STATE, "rooms/lounge",
            new ResourceState(null, null, null, bare))))).isEmpty();
    }

    @Test
    void theGoldenRampIsValidAndEveryMemberOfItIsRequired() {
        assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":" + RAMP_JSON))).isEmpty();
        for (String member : List.of("commandId", "rampKey", "curve", "from", "to", "mirekFrom", "mirekTo",
                "durationMs", "startAt", "endAt", "thenOff", "state", "failures", "lastProblem")) {
            var node = (tools.jackson.databind.node.ObjectNode) mapper.readTree(RAMP_JSON);
            node.remove(member);
            assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":" + node))).as(member).isNotEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"curve\":\"cubic\"|\"curve\":\"sine\"", "\"rampKey\":\"dusk-1\"|\"rampKey\":\"a b\"",
        "\"from\":60.0|\"from\":101", "\"to\":0|\"to\":-1", "\"mirekFrom\":222|\"mirekFrom\":152",
        "\"mirekTo\":500|\"mirekTo\":501", "\"durationMs\":2100000|\"durationMs\":-1",
        "\"startAt\":\"2026-12-14T22:00:00.000Z\"|\"startAt\":\"2026-12-14T22:00:00Z\"",
        "\"thenOff\":true|\"thenOff\":\"yes\"", "\"failures\":1|\"failures\":-1",
        "\"type\":\"urn:home-control:problem:device-timeout\"|\"type\":\"https://example.com/x\"",
        "\"failedStep\":\"ramp/end\"|\"failedStep\":3", "\"failures\":1|\"failures\":1,\"extra\":true",
        "\"failedStep\":\"ramp/end\"|\"failedStep\":\"ramp/end\",\"detail\":\"x\""})
    void aRampMemberOutOfItsRangeOrAnExtraOneFails(String change) {
        String[] parts = change.split("\\|");
        assertThat(RAMP_JSON).contains(parts[0]);
        assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":" + RAMP_JSON.replace(parts[0], parts[1]))))
            .isNotEmpty();
    }

    @Test
    void aRampNullsAndAStateTheClientDoesNotKnowAreValid() {
        String nulls = RAMP_JSON.replace("\"mirekFrom\":222", "\"mirekFrom\":null")
            .replace("\"mirekTo\":500", "\"mirekTo\":null")
            .replace("\"failedStep\":\"ramp/end\"", "\"failedStep\":null");
        assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":" + nulls))).isEmpty();
        assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":"
            + RAMP_JSON.replace("\"running\"", "\"paused\"")))).isEmpty();
        assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":" + RAMP_JSON.replace(
            "\"lastProblem\":{\"type\":\"urn:home-control:problem:device-timeout\",\"failedStep\":\"ramp/end\"}",
            "\"lastProblem\":null")))).isEmpty();
        assertThat(validate(STATE_JSON.replace("\"ramp\":null", "\"ramp\":[]"))).isNotEmpty();
    }

    @Test
    void aCancelledCommandCarriesAKnownReasonAndAnOptionalByCommandId() {
        String byCommand = codec.encode(event(EventType.COMMAND, "rooms/lounge",
            CommandEventData.cancelled("c1", "ramp", CancelReason.EXTERNAL_CHANGE, "c2")));
        assertThat(validate(byCommand)).isEmpty();
        assertThat(byCommand).contains("\"cancelReason\":\"external-change\"", "\"byCommandId\":\"c2\"");
        assertThat(validate(codec.encode(event(EventType.COMMAND, "rooms/lounge",
            CommandEventData.cancelled("c1", "ramp", CancelReason.DELETED, null))))).isEmpty();
        assertThat(validate(byCommand.replace("external-change", "teleported"))).isNotEmpty();
        assertThat(validate(byCommand.replace("\"byCommandId\":\"c2\"", "\"byCommandId\":2"))).isNotEmpty();
    }

    @Test
    void aCancelledStatusNeedsItsReasonAndNoOtherStatusMayHaveOne() {
        String cancelled = codec.encode(event(EventType.COMMAND, "rooms/lounge",
            CommandEventData.cancelled("c1", "ramp", CancelReason.EXTERNAL_CHANGE, "c2")));
        assertThat(validate(cancelled)).isEmpty();
        assertThat(validate(cancelled.replace("\"cancelReason\":\"external-change\",", ""))).isNotEmpty();
        String succeeded = codec.encode(event(EventType.COMMAND, "rooms/lounge",
            new CommandEventData("c1", "on", CommandEventStatus.SUCCEEDED, null, null, null)));
        assertThat(validate(succeeded)).isEmpty();
        assertThat(validate(succeeded.replace("\"status\":\"succeeded\"",
            "\"status\":\"succeeded\",\"cancelReason\":\"replaced\""))).isNotEmpty();
        assertThat(validate(succeeded.replace("\"status\":\"succeeded\"",
            "\"status\":\"succeeded\",\"byCommandId\":\"c2\""))).isNotEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"intoCommandId\":\"c3\"", "\"noop\":true",
        "\"problem\":{\"type\":\"urn:home-control:problem:stale\",\"title\":\"t\",\"status\":409}"})
    void aCancelledCommandHasNoSurvivorNoNoopAndNoProblem(String extra) {
        String cancelled = codec.encode(event(EventType.COMMAND, "rooms/lounge",
            CommandEventData.cancelled("c1", "ramp", CancelReason.EXTERNAL_CHANGE, "c2")));
        assertThat(validate(cancelled.replace("\"status\":\"cancelled\"", "\"status\":\"cancelled\"," + extra)))
            .isNotEmpty();
    }

    @Test
    void everyCancelReasonTheCodecWritesIsOneTheSchemaKnows() {
        for (CancelReason reason : CancelReason.values()) {
            assertThat(validate(codec.encode(event(EventType.COMMAND, "rooms/lounge",
                CommandEventData.cancelled("c1", "ramp", reason, null))))).as(reason.name()).isEmpty();
        }
    }
}
