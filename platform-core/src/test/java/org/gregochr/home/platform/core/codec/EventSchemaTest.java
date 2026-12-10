package org.gregochr.home.platform.core.codec;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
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
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.GoneState;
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
        + "\"data\":{\"reported\":{\"on\":true},\"desired\":null,\"pendingCommandId\":null}}";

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
            "rooms/lounge", new ResourceState(Map.of("on", true), Map.of("power", true), "c1"),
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
            new ResourceState("on", Map.of("power", false), "c1"))))).isEmpty();
    }

    @Test
    void everyCommandOutcomeFromTheCodecIsValid() {
        Problem problem = new Problem(ProblemType.RATE_LIMITED, "Rate limited", "Bridge said 429",
            Map.of("retryAfter", "2"));
        for (CommandEventStatus status : CommandEventStatus.values()) {
            CommandEventData data = new CommandEventData("c1", "on", status, "c2", true, problem);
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
            new ResourceState(GoneState.of("abc"), null, null))))).isEmpty();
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
            + "{\"reported\":null,\"desired\":null,\"pendingCommandId\":null}}}}";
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
}
