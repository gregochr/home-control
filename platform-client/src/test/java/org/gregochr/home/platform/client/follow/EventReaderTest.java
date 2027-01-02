package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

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
    private static final EventReader HEADERS = new EventReader("sonos", 100_000, EventReading.HEADER_ONLY);

    @ParameterizedTest
    @ValueSource(strings = {"1e400", "{\"n\":NUMBER}", "{\"LONG\":1}", "DEEP"})
    void whenOnlyTheHeaderIsReadDataOverTheUsualLimitsIsHandedOverAsItWasWritten(String shape) {
        String absurd = shape.replace("NUMBER", "9".repeat(2_000)).replace("LONG", "n".repeat(60_000))
            .replace("DEEP", "[".repeat(2_000) + "]".repeat(2_000));
        String payload = envelope("occurrence", ",\"data\":" + absurd);

        assertThat(HEADERS.read(payload, "run1-5").orElseThrow().data()).isEqualTo(absurd);
    }

    @ParameterizedTest
    @ValueSource(strings = {"[1]", "{\"type\":\"state\",\"epoch\":\"e\",\"seq\":1}",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1} {}", "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1,\"data\":NaN}",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":99999999999999999999}",
        "{\"type\":\"x\",\"epoch\":\"\",\"seq\":1}", "{\"epoch\":\"e\",\"seq\":1}",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1.5}", "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":-2}",
        "{\"type\":\"x\",\"seq\":1}", "{\"type\":7,\"epoch\":\"e\",\"seq\":1}", "", "7", "[]", "{", "{\"type\"",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1,}", "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1]",
        "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":1}x"})
    void whenOnlyTheHeaderIsReadAPayloadThatIsNotAnEnvelopeIsStillRefused(String payload) {
        assertThat(HEADERS.read(payload, null)).isEmpty();
    }

    @Test
    void theHeaderAloneReadsAsTheWholeEventDoes() {
        String payload = envelope("state", ",\"ts\":\"2026-12-27T01:02:03.400Z\",\"resource\":\"rooms/a\","
            + "\"data\": { \"a\": 1 }");

        assertThat(HEADERS.read(payload, "run1-5")).isEqualTo(reader.read(payload, "run1-5")).isPresent();
    }

    @Test
    void thePayloadsSizeLimitIsTheOneGiven() {
        String payload = envelope("occurrence", ",\"data\":\"" + "x".repeat(200) + "\"");

        assertThat(new EventReader("sonos", 100, EventReading.CHECKED).read(payload, null)).isEmpty();
        assertThat(new EventReader("sonos", 100, EventReading.HEADER_ONLY).read(payload, null)).isEmpty();
        assertThat(new EventReader("sonos", 1_000, EventReading.CHECKED).read(payload, null)).isPresent();
    }
    @Test
    void theHeaderAloneNamesNoResourceForASnapshotAndSaysNullForNoData() {
        StreamEvent event = HEADERS.read(envelope("snapshot", ",\"resource\":\"rooms/a\""), "run1-5").orElseThrow();

        assertThat(event.resource()).isNull();
        assertThat(event.data()).isEqualTo("null");
    }

    @Test
    void aDepthOfOneIsTheLeastThatIsTaken() {
        assertThat(new EventReading(1, false).maxDepth()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void aDepthThatIsNotPositiveIsRefused(int depth) {
        assertThatThrownBy(() -> new EventReading(depth, false)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("maxDepth");
    }

    @Test
    void theCheckedReadingStopsAtThirtyTwoDeep() {
        String within = "[".repeat(31) + "]".repeat(31);
        String over = "[".repeat(32) + "]".repeat(32);
        EventReader checked = new EventReader("sonos", 1_000, EventReading.CHECKED);

        assertThat(checked.read(envelope("occurrence", ",\"data\":" + within), null)).isPresent();
        assertThat(checked.read(envelope("occurrence", ",\"data\":" + over), null)).isEmpty();
    }

    @Test
    void theFirstSeqIsNought() {
        String first = "{\"type\":\"x\",\"epoch\":\"e\",\"seq\":0}";

        assertThat(reader.read(first, null)).isPresent();
        assertThat(HEADERS.read(first, null)).isPresent();
    }
    /** A resource's names are its own affair: even many that hash alike in the parser's eyes. */
    @Test
    void whenOnlyTheHeaderIsReadNamesThatHashAlikeAreHandedOverAsTheyWere() {
        String names = IntStream.range(0, 1_024)
            .mapToObj(number -> IntStream.range(0, 10)
                .mapToObj(pair -> (number >> pair & 1) == 0 ? "Ab" : "BA").collect(Collectors.joining()))
            .map(name -> "\"" + name + "\":1").collect(Collectors.joining(",", "{", "}"));

        assertThat(HEADERS.read(envelope("occurrence", ",\"data\":" + names), null)).get()
            .extracting(StreamEvent::data).isEqualTo(names);
    }

    /** The envelope is one level itself. */
    @Test
    void whenOnlyTheHeaderIsReadNestingStopsAtAHundredThousandDeep() {
        EventReader reader = new EventReader("sonos", 1_000_000, EventReading.HEADER_ONLY);
        String within = "[".repeat(99_999) + "]".repeat(99_999);
        String over = "[".repeat(100_000) + "]".repeat(100_000);

        assertThat(reader.read(envelope("occurrence", ",\"data\":" + within), null)).get()
            .extracting(StreamEvent::data).isEqualTo(within);
        assertThat(reader.read(envelope("occurrence", ",\"data\":" + over), null)).isEmpty();
    }
}
