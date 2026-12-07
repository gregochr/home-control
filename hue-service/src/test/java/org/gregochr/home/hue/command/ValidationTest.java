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
import tools.jackson.databind.node.JsonNodeFactory;

/** Every request-body rule, boundary and message, with no Spring and no queues. */
class ValidationTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode json(String text) {
        return MAPPER.readTree(text);
    }

    private static void assertInvalid(Runnable call, String detail) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(CommandRejectedException.class, e -> {
            assertThat(e.problem().type()).isEqualTo(ProblemType.INVALID_REQUEST);
            assertThat(e.problem().detail()).isEqualTo(detail);
        });
    }

    // ---- bodies and transitions ----

    @Test
    void aMissingNullOrMissingNodeBodyCountsAsEmpty() {
        assertThat(Validation.transition(null)).isNull();
        assertThat(Validation.transition(JsonNodeFactory.instance.nullNode())).isNull();
        assertThat(Validation.transition(JsonNodeFactory.instance.missingNode())).isNull();
        assertThat(Validation.transition(json("{}"))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"[]", "[1]", "\"x\"", "5", "true"})
    void aBodyThatIsNotAnObjectIsRefused(String body) {
        JsonNode node = json(body);
        assertInvalid(() -> Validation.transition(node), "The body must be a JSON object");
        assertInvalid(() -> Validation.light(node), "The body must be a JSON object");
        assertInvalid(() -> Validation.recall(node), "The body must be a JSON object");
        assertInvalid(() -> Validation.restore(node), "The body must be a JSON object");
    }

    @Test
    void aTransitionIsKeptAtItsBoundsAndUnknownFieldsAreIgnored() {
        assertThat(Validation.transition(json("{\"transitionMs\":0}"))).isZero();
        assertThat(Validation.transition(json("{\"transitionMs\":1}"))).isEqualTo(1);
        assertThat(Validation.transition(json("{\"transitionMs\":6553500}"))).isEqualTo(6_553_500);
        assertThat(Validation.transition(json("{\"transitionMs\":400,\"colour\":\"red\"}"))).isEqualTo(400);
        assertThat(Validation.MAX_TRANSITION_MS).isEqualTo(6_553_500);
    }

    @Test
    void aNullTransitionCountsAsAbsent() {
        assertThat(Validation.transition(json("{\"transitionMs\":null}"))).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "6553501", "1.5", "1.0", "\"50\"", "true", "[]", "{}", "3000000000",
        "-3000000000"})
    void aTransitionOutOfRangeOrNotAnIntegerIsRefusedWithItsRange(String value) {
        assertInvalid(() -> Validation.transition(json("{\"transitionMs\":" + value + "}")),
            "transitionMs must be an integer from 0 to 6553500");
    }

    // ---- light ----

    @Test
    void aLightNeedsAtLeastOneOfOnBrightnessAndMirek() {
        String detail = "Give at least one of on, brightness and mirek";
        assertInvalid(() -> Validation.light(null), detail);
        assertInvalid(() -> Validation.light(json("{}")), detail);
        assertInvalid(() -> Validation.light(json("{\"transitionMs\":100}")), detail);
        assertInvalid(() -> Validation.light(json("{\"on\":null,\"brightness\":null,\"mirek\":null}")), detail);
    }

    @Test
    void anyOneOfTheThreeIsEnough() {
        assertThat(Validation.light(json("{\"on\":true}")))
            .isEqualTo(new Validation.LightRequest(true, null, null, null));
        assertThat(Validation.light(json("{\"brightness\":40}")))
            .isEqualTo(new Validation.LightRequest(null, 40.0, null, null));
        assertThat(Validation.light(json("{\"mirek\":300}")))
            .isEqualTo(new Validation.LightRequest(null, null, 300, null));
    }

    @Test
    void aFullLightBodyIsReadFieldByField() {
        assertThat(Validation.light(json("{\"on\":true,\"brightness\":12.5,\"mirek\":250,\"transitionMs\":900}")))
            .isEqualTo(new Validation.LightRequest(true, 12.5, 250, 900));
    }

    @Test
    void onFalseAloneIsAcceptedAndCarriesItsTransition() {
        assertThat(Validation.light(json("{\"on\":false}")))
            .isEqualTo(new Validation.LightRequest(false, null, null, null));
        assertThat(Validation.light(json("{\"on\":false,\"transitionMs\":70}")))
            .isEqualTo(new Validation.LightRequest(false, null, null, 70));
    }

    @Test
    void onFalseWithBrightnessOrMirekIsRefused() {
        String detail = "brightness and mirek cannot be set with on:false";
        assertInvalid(() -> Validation.light(json("{\"on\":false,\"brightness\":10}")), detail);
        assertInvalid(() -> Validation.light(json("{\"on\":false,\"mirek\":300}")), detail);
        assertInvalid(() -> Validation.light(json("{\"on\":false,\"brightness\":10,\"mirek\":300}")), detail);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"true\"", "1", "0", "[]", "{}"})
    void onMustBeABoolean(String value) {
        assertInvalid(() -> Validation.light(json("{\"on\":" + value + "}")), "on must be true or false");
    }

    @Test
    void mirekIsKeptAtItsBoundsAndRefusedOutsideThem() {
        assertThat(Validation.MIN_MIREK).isEqualTo(153);
        assertThat(Validation.MAX_MIREK).isEqualTo(500);
        assertThat(Validation.light(json("{\"mirek\":153}")).mirek()).isEqualTo(153);
        assertThat(Validation.light(json("{\"mirek\":154}")).mirek()).isEqualTo(154);
        assertThat(Validation.light(json("{\"mirek\":499}")).mirek()).isEqualTo(499);
        assertThat(Validation.light(json("{\"mirek\":500}")).mirek()).isEqualTo(500);
        for (String bad : new String[] {"152", "501", "300.5", "\"300\""}) {
            assertInvalid(() -> Validation.light(json("{\"mirek\":" + bad + "}")),
                "mirek must be an integer from 153 to 500");
        }
    }

    @Test
    void aLightTransitionHasTheSameRangeAsEveryOtherCommand() {
        assertThat(Validation.light(json("{\"on\":true,\"transitionMs\":6553500}")).transitionMs())
            .isEqualTo(6_553_500);
        assertInvalid(() -> Validation.light(json("{\"on\":true,\"transitionMs\":6553501}")),
            "transitionMs must be an integer from 0 to 6553500");
        assertInvalid(() -> Validation.light(json("{\"on\":true,\"transitionMs\":-1}")),
            "transitionMs must be an integer from 0 to 6553500");
    }

    // ---- brightness ----

    @Test
    void brightnessIsKeptFromJustAboveZeroToOneHundred() {
        assertThat(Validation.light(json("{\"brightness\":0.01}")).brightness()).isEqualTo(0.01);
        assertThat(Validation.light(json("{\"brightness\":1}")).brightness()).isEqualTo(1.0);
        assertThat(Validation.light(json("{\"brightness\":99.99}")).brightness()).isEqualTo(99.99);
        assertThat(Validation.light(json("{\"brightness\":100}")).brightness()).isEqualTo(100.0);
        assertThat(Validation.light(json("{\"brightness\":100.00}")).brightness()).isEqualTo(100.0);
    }

    @Test
    void brightnessOfTwoDecimalsIsKeptAndTrailingZerosDoNotCount() {
        assertThat(Validation.light(json("{\"brightness\":33.33}")).brightness()).isEqualTo(33.33);
        assertThat(Validation.light(json("{\"brightness\":33.30}")).brightness()).isEqualTo(33.3);
        assertThat(Validation.light(json("{\"brightness\":33.5000}")).brightness()).isEqualTo(33.5);
    }

    @ParameterizedTest
    @ValueSource(strings = {"33.333", "33.001", "0.001", "50.0001"})
    void brightnessWithMoreThanTwoDecimalsIsRefusedNeverRounded(String value) {
        assertInvalid(() -> Validation.light(json("{\"brightness\":" + value + "}")),
            "brightness must have at most two decimal places");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "0.0", "-1", "-0.01", "100.01", "101", "1000"})
    void brightnessAtOrBelowZeroOrAboveOneHundredIsRefused(String value) {
        assertInvalid(() -> Validation.light(json("{\"brightness\":" + value + "}")),
            "brightness must be more than 0 and at most 100");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"50\"", "true", "[]", "{}"})
    void brightnessMustBeANumber(String value) {
        assertInvalid(() -> Validation.light(json("{\"brightness\":" + value + "}")),
            "brightness must be a number");
    }

    @Test
    void aBrightnessTooBigForADoubleIsRefusedAsNotFinite() {
        assertInvalid(() -> Validation.light(json("{\"brightness\":1e999}")),
            "brightness must be a finite number");
    }

    // ---- recall ----

    @Test
    void anEmptyRecallBodyIsTheActiveSceneWithNothingElse() {
        Validation.RecallRequest expected = new Validation.RecallRequest(null, RecallMode.ACTIVE, null);
        assertThat(Validation.recall(null)).isEqualTo(expected);
        assertThat(Validation.recall(json("{}"))).isEqualTo(expected);
        assertThat(Validation.recall(json("{\"mode\":null}"))).isEqualTo(expected);
    }

    @Test
    void aRecallReadsItsThreeFields() {
        assertThat(Validation.recall(json("{\"mode\":\"dynamic\",\"brightness\":60,\"transitionMs\":3000}")))
            .isEqualTo(new Validation.RecallRequest(60.0, RecallMode.DYNAMIC, 3000));
        assertThat(Validation.recall(json("{\"mode\":\"static\"}")).mode()).isEqualTo(RecallMode.STATIC);
        assertThat(Validation.recall(json("{\"mode\":\"active\"}")).mode()).isEqualTo(RecallMode.ACTIVE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"loud\"", "\"Static\"", "\"\"", "\"dynamic_palette\"", "1", "true", "[]", "{}"})
    void aRecallModeThatIsNotOneOfTheThreeIsRefused(String value) {
        assertInvalid(() -> Validation.recall(json("{\"mode\":" + value + "}")),
            "mode must be active, static or dynamic");
    }

    @Test
    void aRecallChecksItsBrightnessAndTransition() {
        assertInvalid(() -> Validation.recall(json("{\"brightness\":101}")),
            "brightness must be more than 0 and at most 100");
        assertInvalid(() -> Validation.recall(json("{\"transitionMs\":-1}")),
            "transitionMs must be an integer from 0 to 6553500");
    }

    @Test
    void theRecallModesKnowTheirBridgeActions() {
        assertThat(RecallMode.ACTIVE.action()).isEqualTo("active");
        assertThat(RecallMode.STATIC.action()).isEqualTo("static");
        assertThat(RecallMode.DYNAMIC.action()).isEqualTo("dynamic_palette");
        assertThat(RecallMode.parse("dynamic")).contains(RecallMode.DYNAMIC);
        assertThat(RecallMode.parse("dynamic_palette")).isEmpty();
        assertThat(RecallMode.parse(null)).isEmpty();
    }

    // ---- restore ----

    @Test
    void aRestoreWithATransitionIsThatLengthWithNoCap() {
        assertThat(Validation.restore(json("{\"transitionMs\":0}"))).isZero();
        assertThat(Validation.restore(json("{\"transitionMs\":1800000}"))).isEqualTo(1_800_000);
        assertThat(Validation.restore(json("{\"transitionMs\":6553501}"))).isEqualTo(6_553_501);
        assertThat(Validation.restore(json("{\"transitionMs\":2147483647}"))).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void aRestoreWithPositionAndDurationIsTheTimeLeft() {
        assertThat(Validation.restore(json("{\"positionMs\":7000,\"durationMs\":10000}"))).isEqualTo(3000);
        assertThat(Validation.restore(json("{\"positionMs\":0,\"durationMs\":10000}"))).isEqualTo(10_000);
        assertThat(Validation.restore(json("{\"positionMs\":10000,\"durationMs\":10000}"))).isZero();
        assertThat(Validation.restore(json("{\"positionMs\":9999,\"durationMs\":10000}"))).isEqualTo(1);
    }

    @Test
    void aRestoreBodyNeedsOneFormOrTheOther() {
        String both = "Give either transitionMs or positionMs with durationMs, not both";
        assertInvalid(() -> Validation.restore(json("{\"transitionMs\":1,\"positionMs\":0}")), both);
        assertInvalid(() -> Validation.restore(json("{\"transitionMs\":1,\"durationMs\":5}")), both);
        assertInvalid(() -> Validation.restore(json("{\"transitionMs\":1,\"positionMs\":0,\"durationMs\":5}")), both);
        String neither = "Give transitionMs, or both positionMs and durationMs";
        assertInvalid(() -> Validation.restore(null), neither);
        assertInvalid(() -> Validation.restore(json("{}")), neither);
        assertInvalid(() -> Validation.restore(json("{\"positionMs\":0}")), neither);
        assertInvalid(() -> Validation.restore(json("{\"durationMs\":5}")), neither);
    }

    @Test
    void aPositionPastTheDurationIsRefused() {
        assertInvalid(() -> Validation.restore(json("{\"positionMs\":10001,\"durationMs\":10000}")),
            "positionMs must not be more than durationMs");
    }

    @ParameterizedTest
    @ValueSource(strings = {"-1", "1.5", "\"5\"", "true", "2147483648"})
    void everyRestoreFieldMustBeANonNegativeInteger(String value) {
        String range = " must be an integer from 0 to 2147483647";
        assertInvalid(() -> Validation.restore(json("{\"transitionMs\":" + value + "}")), "transitionMs" + range);
        assertInvalid(() -> Validation.restore(json("{\"positionMs\":" + value + ",\"durationMs\":5}")),
            "positionMs" + range);
        assertInvalid(() -> Validation.restore(json("{\"positionMs\":0,\"durationMs\":" + value + "}")),
            "durationMs" + range);
    }
}
