package org.gregochr.home.platform.core.codec;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CommandEventData;
import org.gregochr.home.platform.core.state.CommandEventStatus;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.SnapshotData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

/** Golden JSON for every event and outcome type. */
class EventCodecTest {

    private static final String EPOCH = "0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d";
    private static final Instant TS = Instant.parse("2026-12-05T10:00:00.123Z");
    private static final String HEAD = "\"service\":\"hue\"";
    private static final String TAIL = "\"epoch\":\"" + EPOCH + "\",\"ts\":\"2026-12-05T10:00:00.123Z\"";

    private final EventCodec codec = EventCodec.withDefaultMapper();

    private static Event event(EventType type, long seq, String resource, Object data) {
        return new Event(type, ResourceKey.of("hue"), resource, seq, EPOCH, TS, data);
    }

    @Test
    void aSnapshotOmitsTheResourceAndKeysEveryStateByPath() {
        Map<String, Object> desired = new LinkedHashMap<>();
        desired.put("power", true);
        desired.put("brightness", 40);
        SnapshotData data = new SnapshotData(Map.of(
            "rooms/lounge", new ResourceState(Map.of("on", true), desired, "c1", null),
            "rooms/kitchen", ResourceState.EMPTY));
        assertThat(codec.encode(event(EventType.SNAPSHOT, 7, null, data))).isEqualTo(
            "{\"type\":\"snapshot\"," + HEAD + ",\"seq\":7," + TAIL + ",\"data\":{\"resources\":{"
                + "\"rooms/kitchen\":{\"reported\":null,\"desired\":null,\"pendingCommandId\":null,\"ramp\":null},"
                + "\"rooms/lounge\":{\"reported\":{\"on\":true},\"desired\":{\"power\":true,\"brightness\":40},"
                + "\"pendingCommandId\":\"c1\",\"ramp\":null}}}}");
    }

    @Test
    void aSnapshotOfNoResourcesHasAnEmptyMap() {
        assertThat(codec.encode(event(EventType.SNAPSHOT, 0, null, new SnapshotData(Map.of())))).isEqualTo(
            "{\"type\":\"snapshot\"," + HEAD + ",\"seq\":0," + TAIL + ",\"data\":{\"resources\":{}}}");
    }

    @Test
    void aStateEventCarriesTheFullStateWithNullsSpelledOut() {
        ResourceState state = new ResourceState(Map.of("on", true), null, null, null);
        assertThat(codec.encode(event(EventType.STATE, 8, "rooms/lounge", state))).isEqualTo(
            "{\"type\":\"state\"," + HEAD + ",\"resource\":\"rooms/lounge\",\"seq\":8," + TAIL
                + ",\"data\":{\"reported\":{\"on\":true},\"desired\":null,\"pendingCommandId\":null,\"ramp\":null}}");
    }

    @Test
    void aStateEventWithEveryPartSet() {
        ResourceState state = new ResourceState("on", Map.of("power", false), "7b0c", null);
        assertThat(codec.encode(event(EventType.STATE, 9, "zones/cinema", state))).isEqualTo(
            "{\"type\":\"state\"," + HEAD + ",\"resource\":\"zones/cinema\",\"seq\":9," + TAIL
                + ",\"data\":{\"reported\":\"on\",\"desired\":{\"power\":false},\"pendingCommandId\":\"7b0c\","
                + "\"ramp\":null}}");
    }

    @Test
    void aSucceededCommandHasOnlyItsRequiredMembers() {
        CommandEventData data = new CommandEventData("c1", "on", CommandEventStatus.SUCCEEDED, null, null, null);
        assertThat(codec.encode(event(EventType.COMMAND, 10, "rooms/lounge", data))).isEqualTo(
            "{\"type\":\"command\"," + HEAD + ",\"resource\":\"rooms/lounge\",\"seq\":10," + TAIL
                + ",\"data\":{\"commandId\":\"c1\",\"command\":\"on\",\"status\":\"succeeded\"}}");
    }

    @Test
    void aCancelledOutPairIsASucceededNoop() {
        CommandEventData data = new CommandEventData("c1", "toggle", CommandEventStatus.SUCCEEDED, null, true,
            null);
        assertThat(codec.encode(event(EventType.COMMAND, 11, "rooms/lounge", data))).contains(
            "\"data\":{\"commandId\":\"c1\",\"command\":\"toggle\",\"status\":\"succeeded\",\"noop\":true}}");
    }

    @Test
    void aNoopOfFalseIsStillWritten() {
        CommandEventData data = new CommandEventData("c1", "toggle", CommandEventStatus.SUCCEEDED, null, false,
            null);
        assertThat(codec.encode(event(EventType.COMMAND, 11, "rooms/lounge", data)))
            .contains("\"status\":\"succeeded\",\"noop\":false}}");
    }

    @Test
    void supersededAndMergedCommandsNameTheSurvivor() {
        CommandEventData superseded = new CommandEventData("c1", "set-volume", CommandEventStatus.SUPERSEDED,
            "c2", null, null);
        CommandEventData merged = new CommandEventData("c3", "volume-up", CommandEventStatus.MERGED, "c4", null,
            null);
        assertThat(codec.encode(event(EventType.COMMAND, 12, "rooms/lounge", superseded))).contains(
            "\"data\":{\"commandId\":\"c1\",\"command\":\"set-volume\",\"status\":\"superseded\","
                + "\"intoCommandId\":\"c2\"}}");
        assertThat(codec.encode(event(EventType.COMMAND, 13, "rooms/lounge", merged))).contains(
            "\"data\":{\"commandId\":\"c3\",\"command\":\"volume-up\",\"status\":\"merged\","
                + "\"intoCommandId\":\"c4\"}}");
    }

    @Test
    void aDroppedStaleCommandUsesTheSnakeCaseName() {
        CommandEventData data = new CommandEventData("c1", "playpause", CommandEventStatus.DROPPED_STALE, null,
            null, null);
        assertThat(codec.encode(event(EventType.COMMAND, 14, "rooms/lounge", data)))
            .contains("\"status\":\"dropped_stale\"}}");
    }

    @Test
    void aFailedCommandCarriesItsProblemInRfc9457Shape() {
        Problem problem = new Problem(ProblemType.DEVICE_OFFLINE, "Device offline", "The speaker did not answer",
            null);
        CommandEventData data = new CommandEventData("c2", "volume-up", CommandEventStatus.FAILED, null, null,
            problem);
        assertThat(codec.encode(event(EventType.COMMAND, 15, "rooms/lounge", data))).contains(
            "\"data\":{\"commandId\":\"c2\",\"command\":\"volume-up\",\"status\":\"failed\",\"problem\":{"
                + "\"type\":\"urn:home-control:problem:device-offline\",\"title\":\"Device offline\","
                + "\"status\":503,\"detail\":\"The speaker did not answer\"}}}");
    }

    @Test
    void aProblemWithoutDetailLeavesItOutAndFlattensItsExtensions() {
        Map<String, String> extensions = new LinkedHashMap<>();
        extensions.put("retryAfter", "2");
        extensions.put("bridge", "hue1");
        Problem problem = new Problem(ProblemType.RATE_LIMITED, "Rate limited", null, extensions);
        CommandEventData data = new CommandEventData("c2", "all-off", CommandEventStatus.FAILED, null, null,
            problem);
        assertThat(codec.encode(event(EventType.COMMAND, 16, "rooms/lounge", data))).contains(
            "\"problem\":{\"type\":\"urn:home-control:problem:rate-limited\",\"title\":\"Rate limited\","
                + "\"status\":503,\"retryAfter\":\"2\",\"bridge\":\"hue1\"}}}");
    }

    @Test
    void anOccurrenceCarriesTheServiceDefinedData() {
        assertThat(codec.encode(event(EventType.OCCURRENCE, 17, "doorbells/front", Map.of("kind", "ring"))))
            .isEqualTo("{\"type\":\"occurrence\"," + HEAD + ",\"resource\":\"doorbells/front\",\"seq\":17," + TAIL
                + ",\"data\":{\"kind\":\"ring\"}}");
    }

    @Test
    void theTimestampIsUtcWithMillisecondsEvenWhenTheyAreZeroOrFinerThanThat() {
        Event zero = new Event(EventType.OCCURRENCE, ResourceKey.of("hue"), "a/b", 1, EPOCH,
            Instant.parse("2026-12-05T10:00:00Z"), Map.of());
        Event fine = new Event(EventType.OCCURRENCE, ResourceKey.of("hue"), "a/b", 1, EPOCH,
            Instant.parse("2026-12-05T10:00:00.123456789Z"), Map.of());
        Event leap = new Event(EventType.OCCURRENCE, ResourceKey.of("hue"), "a/b", 1, EPOCH,
            Instant.parse("2026-01-02T03:04:05.006Z"), Map.of());
        assertThat(codec.encode(zero)).contains("\"ts\":\"2026-12-05T10:00:00.000Z\"");
        assertThat(codec.encode(fine)).contains("\"ts\":\"2026-12-05T10:00:00.123Z\"");
        assertThat(codec.encode(leap)).contains("\"ts\":\"2026-01-02T03:04:05.006Z\"");
    }

    @Test
    void aMapperThatOmitsNullsDoesNotChangeTheShapes() {
        JsonMapper terse = JsonMapper.builder().changeDefaultPropertyInclusion(
            value -> value.withValueInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL))
            .build();
        Event event = event(EventType.STATE, 8, "rooms/lounge", ResourceState.EMPTY);
        assertThat(new EventCodec(terse).encode(event)).isEqualTo(codec.encode(event));
    }

    @Test
    void theEpochIsWrittenAsGiven() {
        assertThat(codec.encode(new Event(EventType.OCCURRENCE, ResourceKey.of("hue"), "a/b", 1,
            UUID.fromString(EPOCH).toString(), TS, Map.of()))).contains("\"epoch\":\"" + EPOCH + "\"");
    }

    @Test
    void needsAMapper() {
        assertThatNullPointerException().isThrownBy(() -> new EventCodec(null)).withMessage("mapper");
    }

    @Test
    void anAbandonedCommandUsesItsOwnName() {
        CommandEventData data = new CommandEventData("c1", "on", CommandEventStatus.ABANDONED, null, null, null);
        assertThat(codec.encode(event(EventType.COMMAND, 18, "rooms/lounge", data))).contains(
            "\"data\":{\"commandId\":\"c1\",\"command\":\"on\",\"status\":\"abandoned\"}}");
    }

    @Test
    void aDeviceErrorCarriesItsFailedStepAsAStringExtension() {
        Problem problem = new Problem(ProblemType.DEVICE_ERROR, "Device error", "The speaker refused the group",
            Map.of("failedStep", "group"));
        CommandEventData data = new CommandEventData("c2", "play", CommandEventStatus.FAILED, null, null, problem);
        assertThat(codec.encode(event(EventType.COMMAND, 19, "rooms/lounge", data))).contains(
            "\"problem\":{\"type\":\"urn:home-control:problem:device-error\",\"title\":\"Device error\","
                + "\"status\":502,\"detail\":\"The speaker refused the group\",\"failedStep\":\"group\"}}}");
    }

    @Test
    void theClientAndTheTimesFollowTheProblemInTheirOwnOrder() {
        Problem problem = new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout", null, Map.of());
        CommandEventData data = new CommandEventData("c3", "on", CommandEventStatus.FAILED, null, null, problem)
                .withCaller("deck", Instant.parse("2026-12-05T10:00:00Z"), Instant.parse("2026-12-05T10:00:00.250Z"),
            Instant.parse("2026-12-05T10:00:01.0005Z"));
        assertThat(codec.encode(event(EventType.COMMAND, 20, "rooms/lounge", data))).contains(
            "\"data\":{\"commandId\":\"c3\",\"command\":\"on\",\"status\":\"failed\",\"problem\":{"
                + "\"type\":\"urn:home-control:problem:device-timeout\",\"title\":\"Device timeout\","
                + "\"status\":504},\"clientId\":\"deck\",\"enqueuedAt\":\"2026-12-05T10:00:00.000Z\","
                + "\"startedAt\":\"2026-12-05T10:00:00.250Z\",\"finishedAt\":\"2026-12-05T10:00:01.000Z\"}}");
    }

    @Test
    void aCommandThatNeverStartedLeavesStartedAtOutAndEveryOptionalFieldIsOptional() {
        CommandEventData dropped = new CommandEventData("c4", "on", CommandEventStatus.DROPPED_STALE, null, null,
            null)
            .withCaller("cinema", Instant.parse("2026-12-05T10:00:00Z"), null,
                Instant.parse("2026-12-05T10:00:07Z"));
        assertThat(codec.encode(event(EventType.COMMAND, 21, "rooms/lounge", dropped))).contains(
            "\"status\":\"dropped_stale\",\"clientId\":\"cinema\",\"enqueuedAt\":\"2026-12-05T10:00:00.000Z\","
                + "\"finishedAt\":\"2026-12-05T10:00:07.000Z\"}}");
        CommandEventData bare = new CommandEventData("c5", "on", CommandEventStatus.SUCCEEDED, null, null, null)
            .withCaller(null, null, null, null);
        assertThat(codec.encode(event(EventType.COMMAND, 22, "rooms/lounge", bare)))
            .endsWith("\"status\":\"succeeded\"}}");
    }
    /** The time a heartbeat carries is written as an event's {@code ts} is, so that the two compare as text. */
    @ParameterizedTest
    @CsvSource({"2026-12-05T10:00:00Z, 2026-12-05T10:00:00.000Z",
        "2026-12-05T10:00:00.123999999Z, 2026-12-05T10:00:00.123Z",
        "2026-12-05T11:00:00.5+01:00, 2026-12-05T10:00:00.500Z"})
    void aTimeIsWrittenInUtcWithExactlyThreeDecimalsAsAnEventsTsIs(String at, String written) {
        Instant instant = Instant.parse(at);

        assertThat(EventCodec.timestamp(instant)).isEqualTo(written);
        assertThat(codec.encode(new Event(EventType.STATE, ResourceKey.of("hue"), "rooms/lounge", 1, EPOCH, instant,
            ResourceState.EMPTY))).contains("\"ts\":\"" + written + "\"");
    }
}
