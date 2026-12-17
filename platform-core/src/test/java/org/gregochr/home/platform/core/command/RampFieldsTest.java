package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.ramp.Curve;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** The ramp fields both services read the same way. */
class RampFieldsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Duration MAX = Duration.ofHours(4);

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    private static void rejected(Runnable read, String field) {
        assertThatThrownBy(read::run).isInstanceOfSatisfying(CommandRejectedException.class, e -> {
            assertThat(e.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(e.problem().detail()).contains(field);
        });
    }

    private static final String TEN = "0123456789";
    private static final String SIXTY_FOUR = TEN + TEN + TEN + TEN + TEN + TEN + "0123";

    @ParameterizedTest
    @ValueSource(strings = {"a", "wake-1", "A.b_c-9", SIXTY_FOUR})
    void aKeyOfLettersDigitsAndTheThreeMarksIsAccepted(String key) {
        assertThat(RampFields.rampKey(json("{\"rampKey\":\"" + key + "\"}"))).isEqualTo(key);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"rampKey\":null}", "{\"rampKey\":\"\"}", "{\"rampKey\":5}",
        "{\"rampKey\":\"a b\"}", "{\"rampKey\":\"a/b\"}",
        "{\"rampKey\":\"01234567890123456789012345678901234567890123456789012345678901234\"}"})
    void aMissingOrBadKeyIsRefused(String body) {
        rejected(() -> RampFields.rampKey(json(body)), "rampKey");
    }

    @Test
    void everyNamedCurveIsRead() {
        for (Curve curve : Curve.values()) {
            assertThat(RampFields.curve(json("{\"curve\":\"" + curve.wire() + "\"}"))).isEqualTo(curve);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"curve\":\"CUBIC\"}", "{\"curve\":\"ease\"}", "{\"curve\":1}"})
    void aMissingOrUnknownCurveIsRefused(String body) {
        rejected(() -> RampFields.curve(json(body)), "curve");
    }

    @Test
    void theDurationRunsFromOneSecondToTheMaximum() {
        assertThat(RampFields.durationMs(json("{\"durationMs\":1000}"), MAX)).isEqualTo(1000);
        assertThat(RampFields.durationMs(json("{\"durationMs\":14400000}"), MAX)).isEqualTo(14_400_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"durationMs\":999}", "{\"durationMs\":14400001}", "{\"durationMs\":1000.5}",
        "{\"durationMs\":\"2000\"}", "{\"durationMs\":99999999999999999999}", "{\"durationMs\":-5}"})
    void aDurationOutOfRangeOrNotAnIntegerIsRefused(String body) {
        rejected(() -> RampFields.durationMs(json(body), MAX), "durationMs");
    }

    @Test
    void aStartAtWithAnOffsetIsReadAsAnInstant() {
        assertThat(RampFields.startAt(json("{\"startAt\":\"2026-12-14T22:00:00+01:00\"}")))
            .isEqualTo(Instant.parse("2026-12-14T21:00:00Z"));
    }

    @Test
    void anAbsentOrNullStartAtIsNull() {
        assertThat(RampFields.startAt(json("{}"))).isNull();
        assertThat(RampFields.startAt(json("{\"startAt\":null}"))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"startAt\":5}", "{\"startAt\":\"tomorrow\"}", "{\"startAt\":\"2026-12-14T22:00:00\"}"})
    void aStartAtThatIsNotAnInstantWithAnOffsetIsRefused(String body) {
        rejected(() -> RampFields.startAt(json(body)), "startAt");
    }

    @Test
    void thenOffIsAnOptionalBoolean() {
        assertThat(RampFields.thenOff(json("{}"))).isFalse();
        assertThat(RampFields.thenOff(json("{\"thenOff\":null}"))).isFalse();
        assertThat(RampFields.thenOff(json("{\"thenOff\":false}"))).isFalse();
        assertThat(RampFields.thenOff(json("{\"thenOff\":true}"))).isTrue();
        rejected(() -> RampFields.thenOff(json("{\"thenOff\":\"true\"}")), "thenOff");
    }

    @Test
    void aNullBodyHasNoFields() {
        assertThat(RampFields.field(null, "x")).isNull();
    }
}
