package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The header of an envelope, and its data kept as the service wrote it. */
class EventReaderTest {

    private final EventReader reader = new EventReader("sonos");

    private StreamEvent read(String payload) {
        return reader.read(payload, "run1-5").orElseThrow();
    }

    private static String envelope(String type, String rest) {
        return "{\"type\":\"" + type + "\",\"epoch\":\"run1\",\"seq\":5" + rest + "}";
    }

    private String data(String data) {
        return read(envelope("occurrence", ",\"data\":" + data)).data();
    }

    @Test
    void theHeaderIsHandedOverWithTheServicesNameAndTheId() {
        StreamEvent event = read(envelope("state",
            ",\"ts\":\"2026-12-27T01:02:03.400Z\",\"resource\":\"rooms/lounge\",\"data\":{}"));

        assertThat(event).isEqualTo(new StreamEvent("state", "sonos", "run1", 5,
            Instant.parse("2026-12-27T01:02:03.400Z"), "rooms/lounge", "run1-5", "{}"));
    }

    @Test
    void numbersAreNeitherRoundedNorRescaledAndUnknownMembersStay() {
        String written = "{\"a\":33.30,\"b\":1E2,\"c\":-0.0,\"d\":123456789012345678901234567890.0100,"
            + "\"unknown\":{\"x\":[true,false,null,\"\"]}}";

        assertThat(data(written)).isEqualTo(written);
    }

    @Test
    void theDataIsMadeCompactWithoutTouchingItsStrings() {
        assertThat(data("{ \"a b\" : [ 1 ,\r\n\t2 ] , \"q\" : \"say \\\" { \\\\\" , \"u\":\"\\u00e9 é\" }"))
            .isEqualTo("{\"a b\":[1,2],\"q\":\"say \\\" { \\\\\",\"u\":\"\\u00e9 é\"}");
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.50", "\"text  here\"", "true", "null", "[ ]", "{ }", "-7"})
    void dataOfAnyShapeIsTakenWhole(String value) {
        assertThat(data(value + " ")).isEqualTo(value.replace("[ ]", "[]").replace("{ }", "{}"));
    }

    @Test
    void theDataMayComeAnywhereAndTheLastOfTwoWins() {
        String payload = "{\"data\":{\"first\":1},\"other\":{\"data\":2},\"type\":\"occurrence\",\"data\":[\"last\"],"
            + "\"epoch\":\"run1\",\"seq\":5}";

        assertThat(read(payload).data()).isEqualTo("[\"last\"]");
    }

    @Test
    void anEnvelopeWithoutDataHandsOverNullAsText() {
        assertThat(read(envelope("occurrence", "")).data()).isEqualTo("null");
    }

    @Test
    void aTimeThatCannotBeReadIsNoTimeAndTheEventStillCounts() {
        assertThat(read(envelope("occurrence", "")).ts()).isNull();
        assertThat(read(envelope("occurrence", ",\"ts\":\"yesterday\"")).ts()).isNull();
        assertThat(read(envelope("occurrence", ",\"ts\":17")).ts()).isNull();
    }

    @Test
    void aSnapshotNamesNoResource() {
        StreamEvent event = read(envelope("snapshot", ",\"resource\":\"rooms/a\",\"data\":{\"resources\":{}}"));

        assertThat(event.resource()).isNull();
    }

    @Test
    void aCommandMayNameNoResource() {
        assertThat(read(envelope("command", ",\"data\":{}")).resource()).isNull();
        assertThat(read(envelope("command", ",\"resource\":7,\"data\":{}")).resource()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"nonsense", "[]", "{\"type\":\"state\",\"epoch\":\"\",\"seq\":1}",
        "{\"type\":\"state\",\"epoch\":\"\",\"seq\":1,\"resource\":\"a\"}",
        "{\"type\":\"state\",\"epoch\":\"e\",\"seq\":-1,\"resource\":\"a\"}",
        "{\"type\":\"state\",\"epoch\":\"e\",\"seq\":1.5,\"resource\":\"a\"}",
        "{\"type\":\"state\",\"epoch\":\"e\",\"seq\":99999999999999999999,\"resource\":\"a\"}",
        "{\"epoch\":\"e\",\"seq\":1}", "{\"type\":\"state\",\"epoch\":\"e\",\"seq\":1}",
        "{\"type\":null,\"epoch\":\"e\",\"seq\":1}", "{\"type\":7,\"epoch\":\"e\",\"seq\":1}",
        "{\"type\":\"x\",\"seq\":1}", "{\"type\":\"x\",\"epoch\":null,\"seq\":1}",
        "{\"type\":\"x\",\"epoch\":7,\"seq\":1}", "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":\"1\"}",
        "{\"type\":\"x\",\"epoch\":\"e\"}",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1.0}", "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1} {}",
        "{\"type\":\"snapshot\",\"epoch\":\"e\",\"seq\":1,\"data\":{}}"})
    void whatCannotBeReadIsNothing(String payload) {
        assertThat(reader.read(payload, null)).isEmpty();
    }
    @Test
    void theFirstSeqIsNought() {
        assertThat(reader.read("{\"type\":\"x\",\"epoch\":\"e\",\"seq\":0}", null)).isPresent();
    }
}
