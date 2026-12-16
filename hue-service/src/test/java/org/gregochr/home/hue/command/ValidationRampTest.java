package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;

import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every rule of a ramp request, and its 400. */
class ValidationRampTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-05T10:00:00Z");
    private static final String BASE = "\"rampKey\":\"k\",\"curve\":\"linear\",\"durationMs\":60000";

    private final RampWindow window = new RampWindow(new ManualClock(NOW), Duration.ofHours(1), Duration.ofHours(4));

    private RampRequest ramp(String fields) {
        return Validation.ramp(MAPPER.readTree("{" + fields + "}"), window);
    }

    private void rejected(String fields, String detail) {
        assertThatThrownBy(() -> ramp(fields)).isInstanceOfSatisfying(CommandRejectedException.class, e -> {
            assertThat(e.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(e.problem().detail()).contains(detail);
        });
    }

    @Test
    void theLargestTransitionIsTheBridgesMeasuredMaximum() {
        assertThat(Validation.MAX_TRANSITION_MS).isEqualTo(6_000_000);
        assertThat(Validation.transition(MAPPER.readTree("{\"transitionMs\":6000000}"))).isEqualTo(6_000_000);
        assertThatThrownBy(() -> Validation.transition(MAPPER.readTree("{\"transitionMs\":6000001}")))
            .isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void aFullRequestIsReadWithEveryField() {
        RampRequest request = ramp(BASE + ",\"from\":10.5,\"to\":80,\"mirekFrom\":454,\"mirekTo\":250,"
            + "\"startAt\":\"2026-12-05T10:30:00Z\",\"thenOff\":true");

        assertThat(request).isEqualTo(new RampRequest("k", Curve.LINEAR, 10.5, 80.0, 454, 250, 60_000,
            Instant.parse("2026-12-05T10:30:00Z"), true, NOW));
    }

    @Test
    void aMinimalRequestHasNoFromNoColourNoStartAndNoThenOff() {
        assertThat(ramp(BASE + ",\"to\":80")).isEqualTo(new RampRequest("k", Curve.LINEAR, null, 80.0, null, null,
            60_000, null, false, NOW));
    }

    @Test
    void zeroIsAValidBrightnessForFromAndTo() {
        assertThat(ramp(BASE + ",\"from\":0,\"to\":100")).extracting(RampRequest::from, RampRequest::to)
            .containsExactly(0.0, 100.0);
        assertThat(ramp(BASE + ",\"from\":50,\"to\":0").to()).isZero();
    }

    @Test
    void theKeyTheCurveAndTheDurationAreRequired() {
        rejected("\"curve\":\"linear\",\"durationMs\":60000,\"to\":1", "rampKey");
        rejected("\"rampKey\":\"k\",\"durationMs\":60000,\"to\":1", "curve");
        rejected("\"rampKey\":\"k\",\"curve\":\"linear\",\"to\":1", "durationMs");
    }

    @Test
    void toIsRequired() {
        rejected(BASE, "to");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "100.01", "\"50\"", "true", "1.234", "1e400"})
    void aBrightnessOutOfRangeOrWithTooManyDecimalsOrNotANumberIsRefused(String value) {
        rejected(BASE + ",\"to\":" + value, "to");
        rejected(BASE + ",\"from\":" + value + ",\"to\":1", "from");
    }

    @ParameterizedTest
    @ValueSource(strings = {"152", "501", "\"300\"", "300.5"})
    void aColourTemperatureOutOfRangeIsRefused(String value) {
        rejected(BASE + ",\"to\":50,\"mirekTo\":" + value, "mirekTo");
        rejected(BASE + ",\"to\":50,\"mirekFrom\":" + value + ",\"mirekTo\":300", "mirekFrom");
    }

    @Test
    void mirekFromNeedsMirekTo() {
        rejected(BASE + ",\"to\":50,\"mirekFrom\":300", "mirekFrom needs mirekTo");
    }

    @Test
    void aRampThatChangesNothingIsRefused() {
        rejected(BASE + ",\"from\":50,\"to\":50", "must change something");
        rejected(BASE + ",\"from\":50,\"to\":50,\"mirekFrom\":300,\"mirekTo\":300", "must change something");
    }

    @Test
    void aRampWithTheSameBrightnessIsFineWhenTheColourMoves() {
        assertThat(ramp(BASE + ",\"from\":50,\"to\":50,\"mirekFrom\":300,\"mirekTo\":200").mirekTo()).isEqualTo(200);
        assertThat(ramp(BASE + ",\"from\":50,\"to\":50,\"mirekTo\":200").mirekFrom()).isNull();
    }

    @Test
    void withNoFromTheEqualityIsLeftToTheStarterWhichKnowsTheGroup() {
        assertThat(ramp(BASE + ",\"to\":50").from()).isNull();
    }

    @Test
    void aStartInThePastNeedsFromAndMirekFromWithMirekTo() {
        String past = ",\"startAt\":\"2026-12-05T09:00:00Z\"";
        rejected(BASE + ",\"to\":50" + past, "needs from");
        rejected(BASE + ",\"from\":10,\"to\":50,\"mirekTo\":300" + past, "needs mirekFrom");
        assertThat(ramp(BASE + ",\"from\":10,\"to\":50" + past).startAt()).isEqualTo(Instant.parse(
            "2026-12-05T09:00:00Z"));
        assertThat(ramp(BASE + ",\"from\":10,\"to\":50,\"mirekFrom\":400,\"mirekTo\":300" + past).mirekFrom())
            .isEqualTo(400);
    }

    @Test
    void aStartInTheFutureNeedsNeitherFromNorMirekFrom() {
        assertThat(ramp(BASE + ",\"to\":50,\"mirekTo\":300,\"startAt\":\"2026-12-05T10:30:00Z\"").from()).isNull();
    }

    @Test
    void aStartMoreThanAnHourAheadIsRefused() {
        rejected(BASE + ",\"to\":50,\"startAt\":\"2026-12-05T11:00:01Z\"", "startAt");
    }

    @Test
    void aDurationBeyondTheWindowsLongestRampIsRefused() {
        rejected("\"rampKey\":\"k\",\"curve\":\"linear\",\"durationMs\":14400001,\"to\":50", "durationMs");
        assertThat(Validation.ramp(json("{\"rampKey\":\"k\",\"curve\":\"linear\",\"durationMs\":14400000,\"to\":50}"),
            window).durationMs()).isEqualTo(14_400_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "5", "\"x\""})
    void aBodyThatIsNotAnObjectIsRefused(String body) {
        assertThatThrownBy(() -> Validation.ramp(MAPPER.readTree(body), window))
            .isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void aMissingBodyIsRefused() {
        assertThatThrownBy(() -> Validation.ramp(null, window)).isInstanceOf(CommandRejectedException.class);
    }

    @Test
    void theFingerprintIgnoresTheKeyAndSeparatesEveryOtherField() {
        RampRequest base = ramp(BASE + ",\"from\":10,\"to\":50");
        RampRequest otherKey = ramp("\"rampKey\":\"other\",\"curve\":\"linear\",\"durationMs\":60000,\"from\":10,"
            + "\"to\":50");

        assertThat(otherKey.fingerprint()).isEqualTo(base.fingerprint());
        assertThat(ramp(BASE + ",\"from\":11,\"to\":50").fingerprint()).isNotEqualTo(base.fingerprint());
        assertThat(ramp(BASE + ",\"from\":10,\"to\":51").fingerprint()).isNotEqualTo(base.fingerprint());
        assertThat(ramp(BASE + ",\"from\":10,\"to\":50,\"thenOff\":true").fingerprint())
            .isNotEqualTo(base.fingerprint());
        assertThat(ramp(BASE + ",\"from\":10,\"to\":50,\"mirekTo\":300").fingerprint())
            .isNotEqualTo(base.fingerprint());
    }

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }
}
