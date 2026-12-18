package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.time.Duration;
import java.util.OptionalLong;

import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** The call a ramp makes when it gets its slot: what it aims at, how long it fades, and when it turns the lights on. */
class RampCallsTest {

    private static final long SECOND = Ticker.nanos(Duration.ofSeconds(1));
    private static final long START = RampViews.START_TICK;

    private static long transition(RampCalls.Call call) {
        return call.body().path("dynamics").path("duration").asLong();
    }

    private static RampCalls.Call step(RampView ramp, long now, int active, OptionalLong last) {
        return RampCalls.plan(ramp, RampPoint.Kind.STEP, now, active, last);
    }

    /** A linear ramp whose last call lands exactly at {@code now}, so a call at {@code now} is not late. */
    private static RampView dueAt(long now) {
        return RampViews.linear().armed(10, 20).landsAt(now).build();
    }

    @Test
    void aStepFadesForTheIntervalAndAimsAtTheCurveWhereTheFadeEnds() {
        long now = START + 10 * SECOND;
        RampView ramp = dueAt(now);

        RampCalls.Call call = step(ramp, now, 1, OptionalLong.empty());

        assertThat(transition(call)).isEqualTo(1000);
        double aim = ramp.unitsAt(now + SECOND);
        assertThat(call.applied().units()).isEqualTo(aim);
        assertThat(call.body().path("dimming").path("brightness").asDouble())
            .isEqualTo(HueScales.BRIGHTNESS.toValue(aim));
        assertThat(call.body().has("on")).as("the lights are already on").isFalse();
        assertThat(call.applied().landsAtTick()).isEqualTo(now + SECOND);
        assertThat(call.applied().transitionNanos()).as("the glide the call asked for").isEqualTo(SECOND);
    }

    @Test
    void theIntervalGrowsWithTheNumberOfActiveRamps() {
        long now = START + 10 * SECOND;
        RampView ramp = dueAt(now);

        assertThat(transition(step(ramp, now, 3, OptionalLong.empty()))).isEqualTo(3000);
        assertThat(transition(step(ramp, now, 8, OptionalLong.empty()))).isEqualTo(8000);
    }

    @Test
    void theIntervalIsTheRampsSharePlusHowLateTheCallIsPastItsDueTick() {
        RampView ramp = RampViews.linear().build();
        long now = START + 20 * SECOND;

        RampCalls.Call call = step(ramp, now, 2, OptionalLong.of(now - 7 * SECOND));

        assertThat(transition(call)).as("due 6 s ago (a slot after the last call): 2 s share and 6 s late")
            .isEqualTo(8000);
        assertThat(call.applied().units()).isEqualTo(ramp.unitsAt(now + 8 * SECOND));
    }

    @Test
    void afterALongGlideTheNextCallIsBackToTheRampsNormalStep() {
        RampView ramp = RampViews.linear().armed(10, 20).landsAt(START + 20 * SECOND).build();
        long now = START + 20 * SECOND;

        RampCalls.Call call = step(ramp, now, 2, OptionalLong.of(now - Ticker.nanos(Duration.ofMinutes(30))));

        assertThat(transition(call)).as("the glide the last call asked for is not added").isEqualTo(2000);
    }

    @Test
    void aMeasuredIntervalShorterThanTheRampsShareChangesNothing() {
        RampView ramp = RampViews.linear().build();
        long now = START + 20 * SECOND;

        assertThat(transition(step(ramp, now, 2, OptionalLong.of(now - SECOND / 2)))).isEqualTo(2000);
    }

    @Test
    void aStepNeverAimsPastTheEndOfTheRampAndNeverFadesLessThanTheFloor() {
        RampView ramp = RampViews.linear().build();
        long now = ramp.endTick() - Ticker.nanos(Duration.ofMillis(200));

        RampCalls.Call call = step(ramp, now, 1, OptionalLong.empty());

        assertThat(transition(call)).as("500 ms floor, though 200 ms remain").isEqualTo(500);
        assertThat(call.applied().units()).isEqualTo(ramp.plan().toUnits());
    }

    @Test
    void aLongGapBecomesChordsOfAtMostTheBridgesLargestTransition() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 1, 100, null, null,
            Duration.ofHours(4).toMillis());
        RampView ramp = new RampViews.Builder(plan).build();
        long now = START + Ticker.nanos(Duration.ofHours(2));

        RampCalls.Call call = step(ramp, now, 1, OptionalLong.empty());

        assertThat(transition(call)).isEqualTo(Validation.MAX_TRANSITION_MS).isEqualTo(6_000_000);
        assertThat(call.applied().units()).isEqualTo(ramp.unitsAt(now + Ticker.nanos(Duration.ofMillis(6_000_000))));
    }

    @Test
    void theFirstCallOfARampThatIsOffTurnsTheLightsOnAtOnceAtTheLevelOfTheCurveNow() {
        RampView ramp = RampViews.linear().onPending().build();
        long now = START + 10 * SECOND;

        RampCalls.Call call = step(ramp, now, 1, OptionalLong.empty());

        assertThat(call.body().path("on").path("on").asBoolean()).isTrue();
        assertThat(transition(call)).isZero();
        assertThat(call.applied().units()).isEqualTo(ramp.unitsAt(now));
        assertThat(call.applied().carriedOn()).isTrue();
        assertThat(call.applied().landsAtTick()).isEqualTo(now);
        assertThat(call.applied().transitionNanos()).isZero();
    }

    @Test
    void aCallWithNoOnPendingNeverCarriesOn() {
        RampView ramp = RampViews.linear().build();

        assertThat(step(ramp, START + SECOND, 1, OptionalLong.empty()).applied().carriedOn()).isFalse();
    }

    @Test
    void theEndAimsAtTheTargetExactly() {
        RampView ramp = RampViews.linear().build();

        RampCalls.Call call = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty());

        assertThat(call.body().path("dimming").path("brightness").asDouble()).isEqualTo(80.0);
        assertThat(transition(call)).isEqualTo(500);
        assertThat(call.applied().units()).isEqualTo(ramp.plan().toUnits());
    }

    @Test
    void aRampToZeroEndsWithTheOffCall() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 50, 0, null, null, 60_000);
        RampView ramp = new RampViews.Builder(plan).build();

        RampCalls.Call call = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty());

        assertThat(call.body().toString()).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":3000}}");
        assertThat(RampCalls.offAtEnd(ramp)).isTrue();
    }

    @Test
    void aRampWithThenOffEndsWithTheOffCallToo() {
        RampView ramp = RampViews.linear().thenOff().build();

        JsonNode body = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty()).body();

        assertThat(body.toString()).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":3000}}");
    }

    @Test
    void aRampThatStaysOnDoesNotEndWithTheOffCall() {
        assertThat(RampCalls.offAtEnd(RampViews.linear().build())).isFalse();
    }

    @Test
    void theColourTemperatureGoesOnTheSameGroupCallAndLandsOnTheTarget() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 20, 80, 454, 250, 60_000);
        long now = START + 30 * SECOND;
        RampView ramp = new RampViews.Builder(plan).armed(20, 50).landsAt(now).build();

        RampCalls.Call mid = step(ramp, now, 1, OptionalLong.empty());
        RampCalls.Call end = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty());

        assertThat(mid.body().path("color_temperature").path("mirek").asInt())
            .isEqualTo(ramp.mirekAt(now + SECOND)).isBetween(250, 454);
        assertThat(end.body().path("color_temperature").path("mirek").asInt()).isEqualTo(250);
    }

    @Test
    void aColourOnlyRampLeavesTheBrightnessAlone() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 40, 40, 454, 250, 60_000);
        RampView ramp = new RampViews.Builder(plan).build();

        JsonNode body = step(ramp, START + SECOND, 1, OptionalLong.empty()).body();

        assertThat(body.has("dimming")).isFalse();
        assertThat(body.has("color_temperature")).isTrue();
    }

    @Test
    void aColourOnlyCallAimsAtTheBrightnessTheWatchAlreadyExpectsNotAtOneItDidNotSend() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 40, 40, 454, 250, 60_000);
        RampView ramp = new RampViews.Builder(plan).beforeUnits(HueScales.BRIGHTNESS.toUnits(80)).build();

        RampCalls.Call call = step(ramp, START + SECOND, 1, OptionalLong.empty());

        assertThat(call.body().has("dimming")).isFalse();
        assertThat(call.applied().units()).as("the group stays at 80, the level before the ramp")
            .isEqualTo(HueScales.BRIGHTNESS.toUnits(80));
        assertThat(call.applied().mirek()).isBetween(250, 454);
    }

    @Test
    void aColourOnlyCallAfterTheLightsWereTurnedOnKeepsTheLevelThatCallLanded() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 40, 40, 454, 250, 60_000);
        RampView ramp = new RampViews.Builder(plan).armed(HueScales.BRIGHTNESS.toUnits(40),
            HueScales.BRIGHTNESS.toUnits(40)).build();

        assertThat(step(ramp, START + SECOND, 1, OptionalLong.empty()).applied().units())
            .isEqualTo(HueScales.BRIGHTNESS.toUnits(40));
    }

    @Test
    void aCallThatSendsTheBrightnessAimsAtIt() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 20, 80, null, null, 60_000);
        RampView ramp = new RampViews.Builder(plan).beforeUnits(HueScales.BRIGHTNESS.toUnits(50)).build();

        RampCalls.Call call = step(ramp, START + SECOND, 1, OptionalLong.empty());

        assertThat(call.body().has("dimming")).isTrue();
        assertThat(call.applied().units()).isCloseTo(HueScales.BRIGHTNESS.toUnits(
            call.body().path("dimming").path("brightness").asDouble()), within(0.5));
    }

    @Test
    void aColourOnlyRampThatMustTurnTheLightsOnStillSendsTheBrightness() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 40, 40, 454, 250, 60_000);
        RampView ramp = new RampViews.Builder(plan).build();
        RampView pending = new RampViews.Builder(plan).onPending().build();

        JsonNode body = step(pending, START + SECOND, 1, OptionalLong.empty()).body();

        assertThat(body.path("dimming").path("brightness").asDouble()).isEqualTo(40.0);
        assertThat(ramp.onPending()).isFalse();
    }

    @Test
    void aBrightnessOnlyRampNeverSendsAColourTemperatureInAStepOrTheEnd() {
        RampView ramp = RampViews.linear().armed(10, 20).landsAt(START + 10 * SECOND).build();

        JsonNode mid = step(ramp, START + 10 * SECOND, 1, OptionalLong.empty()).body();
        JsonNode end = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty()).body();

        assertThat(mid.has("color_temperature")).isFalse();
        assertThat(end.has("color_temperature")).isFalse();
        assertThat(end.has("dimming")).isTrue();
    }

    @Test
    void theEndOfAColourOnlyRampSendsNoBrightnessAndAimsWhereTheWatchExpects() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 40, 40, 454, 250, 60_000);
        RampView ramp = new RampViews.Builder(plan).beforeUnits(HueScales.BRIGHTNESS.toUnits(80)).build();

        RampCalls.Call end = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty());

        assertThat(end.body().has("dimming")).isFalse();
        assertThat(end.applied().units()).isEqualTo(HueScales.BRIGHTNESS.toUnits(80));
    }

    @Test
    void theOffEndOfAColourOnlyRampRecordsNoBrightnessItDidNotSend() {
        RampPlan plan = RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 40, 40, 454, 250, 60_000);
        RampView ramp = new RampViews.Builder(plan).thenOff().beforeUnits(HueScales.BRIGHTNESS.toUnits(80)).build();

        RampCalls.Call end = RampCalls.plan(ramp, RampPoint.Kind.END, ramp.endTick(), 1, OptionalLong.empty());

        assertThat(end.body().has("dimming")).isFalse();
        assertThat(end.applied().units()).isEqualTo(HueScales.BRIGHTNESS.toUnits(80));
    }
}
