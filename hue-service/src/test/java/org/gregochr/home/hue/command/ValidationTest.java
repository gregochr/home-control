package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every validation rule and its 400. */
class ValidationTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    private static void rejected(Runnable call, String detail) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(CommandRejectedException.class, e -> {
            assertThat(e.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(e.problem().detail()).contains(detail);
        });
    }

    // ---- transition ----

    @Test
    void aMissingNullOrEmptyBodyHasNoTransition() {
        assertThat(Validation.transition(null)).isNull();
        assertThat(Validation.transition(json("null"))).isNull();
        assertThat(Validation.transition(json("{}"))).isNull();
        assertThat(Validation.transition(json("{\"transitionMs\":null}"))).isNull();
        assertThat(Validation.transition(MAPPER.missingNode())).isNull();
    }

    @Test
    void aTransitionIsAnIntegerFromZeroToTheBridgesLimit() {
        assertThat(Validation.transition(json("{\"transitionMs\":0}"))).isZero();
        assertThat(Validation.transition(json("{\"transitionMs\":400}"))).isEqualTo(400);
        assertThat(Validation.transition(json("{\"transitionMs\":6000000}"))).isEqualTo(6_000_000);
        assertThat(Validation.MAX_TRANSITION_MS).isEqualTo(6_000_000);
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "6000001", "1.5", "\"400\"", "true", "[]", "{}", "99999999999",
        "1e400", "-1e400", "99999999999999999999999"})
    void anyOtherTransitionIs400(String value) {
        rejected(() -> Validation.transition(json("{\"transitionMs\":" + value + "}")), "transitionMs");
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "1", "\"x\"", "true"})
    void aBodyThatIsNotAnObjectIs400(String body) {
        rejected(() -> Validation.transition(json(body)), "JSON object");
        rejected(() -> Validation.light(json(body)), "JSON object");
        rejected(() -> Validation.recall(json(body)), "JSON object");
    }

    // ---- light ----

    @Test
    void aLightRequestCarriesWhatItIsGiven() {
        Validation.LightRequest request = Validation.light(json(
            "{\"on\":true,\"brightness\":42.5,\"mirek\":300,\"transitionMs\":900}"));
        assertThat(request).isEqualTo(new Validation.LightRequest(true, 42.5, 300, 900));
    }

    @Test
    void anyOneOfOnBrightnessAndMirekIsEnough() {
        assertThat(Validation.light(json("{\"on\":true}")).on()).isTrue();
        assertThat(Validation.light(json("{\"on\":false}")).on()).isFalse();
        assertThat(Validation.light(json("{\"brightness\":1}")).brightness()).isEqualTo(1.0);
        assertThat(Validation.light(json("{\"mirek\":153}")).mirek()).isEqualTo(153);
        assertThat(Validation.light(json("{\"mirek\":500}")).mirek()).isEqualTo(500);
    }

    @Test
    void aLightRequestWithNoneOfThemIs400() {
        rejected(() -> Validation.light(json("{}")), "at least one of on, brightness and mirek");
        rejected(() -> Validation.light(null), "at least one");
        rejected(() -> Validation.light(json("{\"transitionMs\":100}")), "at least one");
        rejected(() -> Validation.light(json("{\"on\":null,\"brightness\":null}")), "at least one");
    }

    @Test
    void onFalseWithBrightnessOrMirekIs400() {
        rejected(() -> Validation.light(json("{\"on\":false,\"brightness\":10}")), "on:false");
        rejected(() -> Validation.light(json("{\"on\":false,\"mirek\":200}")), "on:false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "1", "0", "[]"})
    void anOnThatIsNotABooleanIs400(String value) {
        rejected(() -> Validation.light(json("{\"on\":" + value + "}")), "on must be true or false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.0", "-5", "100.01", "101", "\"50\"", "true", "[]", "33.333", "0.001",
        "1e400", "-1e400"})
    void aBrightnessOutOfRangeOrTooPreciseOrNotANumberIs400(String value) {
        rejected(() -> Validation.light(json("{\"brightness\":" + value + "}")), "brightness");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.01", "0.5", "1", "33.33", "50", "99.99", "100", "100.00", "12.50"})
    void aBrightnessFromJustAboveZeroToOneHundredWithTwoDecimalsIsAccepted(String value) {
        assertThat(Validation.light(json("{\"brightness\":" + value + "}")).brightness())
            .isEqualTo(Double.parseDouble(value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"152", "501", "0", "-1", "300.5", "\"300\"", "true",
        "1e400", "-1e400", "99999999999999999999"})
    void aMirekOutOfRangeOrNotAnIntegerIs400(String value) {
        rejected(() -> Validation.light(json("{\"mirek\":" + value + "}")), "mirek must be an integer from 153");
    }

    @Test
    void theMirekRangeIsTheBridgesOwn() {
        assertThat(Validation.MIN_MIREK).isEqualTo(153);
        assertThat(Validation.MAX_MIREK).isEqualTo(500);
    }

    @Test
    void aLightRequestsTransitionIsChecked() {
        rejected(() -> Validation.light(json("{\"on\":true,\"transitionMs\":-1}")), "transitionMs");
    }

    // ---- recall ----

    @Test
    void aRecallDefaultsToTheActiveModeWithNothingElse() {
        assertThat(Validation.recall(null)).isEqualTo(new Validation.RecallRequest(null, RecallMode.ACTIVE, null));
        assertThat(Validation.recall(json("{}"))).isEqualTo(new Validation.RecallRequest(null, RecallMode.ACTIVE,
            null));
    }

    @Test
    void aRecallCarriesItsModeBrightnessAndTransition() {
        assertThat(Validation.recall(json("{\"mode\":\"dynamic\",\"brightness\":75,\"transitionMs\":1200}")))
            .isEqualTo(new Validation.RecallRequest(75.0, RecallMode.DYNAMIC, 1200));
        assertThat(Validation.recall(json("{\"mode\":\"static\"}")).mode()).isEqualTo(RecallMode.STATIC);
        assertThat(Validation.recall(json("{\"mode\":null}")).mode()).isEqualTo(RecallMode.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"loud\"", "\"ACTIVE\"", "1", "true", "[]", "\"\""})
    void aModeThatIsNotKnownIs400(String value) {
        rejected(() -> Validation.recall(json("{\"mode\":" + value + "}")), "mode must be active, static or dynamic");
    }

    @Test
    void aRecallsBrightnessAndTransitionAreChecked() {
        rejected(() -> Validation.recall(json("{\"brightness\":0}")), "brightness");
        rejected(() -> Validation.recall(json("{\"brightness\":101}")), "brightness");
        rejected(() -> Validation.recall(json("{\"transitionMs\":6000001}")), "transitionMs");
    }

    // ---- brightness step ----

    @Test
    void aBrightnessStepWithNothingGivenHasNeitherAStepNorATransition() {
        Validation.StepRequest nothing = new Validation.StepRequest(null, null);
        assertThat(Validation.brightnessStep(null)).isEqualTo(nothing);
        assertThat(Validation.brightnessStep(json("{}"))).isEqualTo(nothing);
        assertThat(Validation.brightnessStep(json("{\"step\":null,\"transitionMs\":null}"))).isEqualTo(nothing);
    }

    @Test
    void aBrightnessStepCarriesWhatItIsGivenUpToBothBounds() {
        assertThat(Validation.brightnessStep(json("{\"step\":1,\"transitionMs\":0}")))
            .isEqualTo(new Validation.StepRequest(1, 0));
        assertThat(Validation.brightnessStep(json("{\"step\":100,\"transitionMs\":800}")))
            .isEqualTo(new Validation.StepRequest(100, 800));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "101", "1.5", "\"5\""})
    void aStepOutsideOneToOneHundredIs400(String value) {
        rejected(() -> Validation.brightnessStep(json("{\"step\":" + value + "}")), "step");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "801", "1.5", "\"5\""})
    void aStepsTransitionOutsideZeroToEightHundredIs400(String value) {
        rejected(() -> Validation.brightnessStep(json("{\"transitionMs\":" + value + "}")), "transitionMs");
    }

    // ---- restore ----

    @Test
    void aRestoreGivesItsLengthEitherAsATransitionOrAsAPositionAndADuration() {
        assertThat(Validation.restore(json("{\"transitionMs\":5000}"))).isEqualTo(5000);
        assertThat(Validation.restore(json("{\"positionMs\":1000,\"durationMs\":6000}"))).isEqualTo(5000);
        assertThat(Validation.restore(json("{\"positionMs\":null,\"transitionMs\":7}"))).isEqualTo(7);
    }

    @Test
    void aRestoreWithBothFormsIs400() {
        rejected(() -> Validation.restore(json("{\"transitionMs\":5000,\"positionMs\":0,\"durationMs\":5000}")),
            "not both");
        rejected(() -> Validation.restore(json("{\"transitionMs\":5000,\"durationMs\":5000}")), "not both");
        rejected(() -> Validation.restore(json("{\"transitionMs\":5000,\"positionMs\":0}")), "not both");
    }

    @Test
    void aRestoreWithNeitherFormIs400() {
        rejected(() -> Validation.restore(null), "Give transitionMs");
        rejected(() -> Validation.restore(json("{}")), "Give transitionMs");
        rejected(() -> Validation.restore(json("{\"positionMs\":1000}")), "both positionMs and durationMs");
        rejected(() -> Validation.restore(json("{\"durationMs\":1000}")), "both positionMs and durationMs");
    }

    @Test
    void aPositionPastTheDurationIs400() {
        rejected(() -> Validation.restore(json("{\"positionMs\":6001,\"durationMs\":6000}")), "positionMs");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"transitionMs\":-1}", "{\"positionMs\":-1,\"durationMs\":5}",
        "{\"positionMs\":0,\"durationMs\":-5}", "{\"transitionMs\":1.5}", "{\"transitionMs\":5.0}",
        "{\"transitionMs\":\"5\"}",
        "{\"transitionMs\":2147483648}", "{\"transitionMs\":4294972296}",
        "{\"positionMs\":4294972296,\"durationMs\":4294972297}", "{\"positionMs\":0,\"durationMs\":4294972296}",
        "{\"positionMs\":true,\"durationMs\":5}", "[]"})
    void anyOtherBadRestoreBodyIs400(String body) {
        rejected(() -> Validation.restore(json(body)), "");
    }
}
