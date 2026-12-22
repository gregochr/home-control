package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.DOWN;
import static org.gregochr.home.hue.command.BrightnessStepSpec.Direction.UP;

import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** The exact PUT a brightness step makes, and the steps that make none (STEP-10 4). */
class BrightnessStepExecutorTest extends ExecutorTestBase {

    private static final Lighting LIT = new Lighting(true, 60.0, null, null);

    private Outcome step(ResourceId group, BrightnessStepSpec spec, Lighting before) throws Exception {
        return DirectRuns.run(rig, group, spec, before, spec.desired(before));
    }

    private void change(int number, Consumer<ObjectNode> edit) {
        rig.service.cacheChanged(Fx.changed((ArrayNode data) -> edit.accept(Fx.find(data, number))));
    }

    @Test
    void aStepOnALitGroupSendsTheBridgeADelta() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        assertThat(step(Fx.ROOM_1, new BrightnessStepSpec(UP, 10, null), LIT))
            .isEqualTo(new Outcome.Succeeded(false, null));
        FakeBridge.Recorded request = onlyRequest();
        assertThat(request.method()).isEqualTo("PUT");
        assertThat(request.path()).isEqualTo(HueRig.groupedPath(20));
        assertThat(request.body()).isEqualTo("{\"dimming_delta\":{\"action\":\"up\",\"brightness_delta\":10}}");
    }

    @Test
    void aDownStepWithAFadeSendsADownDeltaAndTheDuration() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        step(Fx.ZONE_A, new BrightnessStepSpec(DOWN, 5, 800), LIT);
        assertThat(onlyRequest().path()).isEqualTo(HueRig.groupedPath(21));
        assertThat(onlyRequest().body()).isEqualTo("{\"dimming_delta\":{\"action\":\"down\",\"brightness_delta\":5},"
            + "\"dynamics\":{\"duration\":800}}");
    }

    @Test
    void anUnknownStateSendsADeltaEitherWay() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), null);
        step(Fx.ROOM_1, new BrightnessStepSpec(DOWN, 5, null), new Lighting(null, null, null, null));
        assertThat(rig.kit.fake().requests()).extracting(FakeBridge.Recorded::body).containsExactly(
            "{\"dimming_delta\":{\"action\":\"up\",\"brightness_delta\":5}}",
            "{\"dimming_delta\":{\"action\":\"down\",\"brightness_delta\":5}}");
    }

    @Test
    void aStepJustAfterARecallSendsADelta() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), new Lighting(true, null, null, "room_1_scene_1"));
        assertThat(onlyRequest().body()).isEqualTo("{\"dimming_delta\":{\"action\":\"up\",\"brightness_delta\":5}}");
    }

    @Test
    void upFromOffTurnsOnAtTheStep() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, 800), OFF);
        step(Fx.ROOM_1, new BrightnessStepSpec(UP, 100, null), OFF);
        assertThat(rig.kit.fake().requests()).extracting(FakeBridge.Recorded::body).containsExactly(
            "{\"on\":{\"on\":true},\"dimming\":{\"brightness\":5},\"dynamics\":{\"duration\":800}}",
            "{\"on\":{\"on\":true},\"dimming\":{\"brightness\":100}}");
    }

    @Test
    void downFromOffIsANoopWithNoCall() throws Exception {
        assertThat(step(Fx.ROOM_1, new BrightnessStepSpec(DOWN, 5, 800), OFF))
            .isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void downFromOffTakesNoLimiterSlotSoItNeverWaitsForOne() throws Exception {
        rig.close();
        rig = HueRig.limited();
        putAnswers(FakeBridge.json(200, HueRig.OK));
        step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), LIT);

        Future<Outcome> down = DirectRuns.async(() -> step(Fx.ROOM_1, new BrightnessStepSpec(DOWN, 5, null), OFF));

        assertThat(down.get(BridgeKit.patience().toSeconds(), TimeUnit.SECONDS))
            .isEqualTo(new Outcome.Succeeded(true, null));
        assertThat(rig.kit.waits()).as("the group slot the first call took was never waited for").isZero();
    }

    private static Problem noBrightness(Outcome outcome) {
        Problem problem = problem(outcome);
        assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(problem.extensions()).containsExactly(java.util.Map.entry("reason", "no-brightness"));
        return problem;
    }

    @Test
    void aGroupWithNoDimmableLightsRefusesBothDirectionsOnOrOffWithNoCall() throws Exception {
        change(20, grouped -> grouped.remove("dimming"));
        noBrightness(step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), ON));
        noBrightness(step(Fx.ROOM_1, new BrightnessStepSpec(DOWN, 5, null), ON));
        noBrightness(step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), OFF));
        noBrightness(step(Fx.ROOM_1, new BrightnessStepSpec(DOWN, 5, null), OFF));
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aDimmingObjectWithNoBrightnessIsNotDimmableEither() throws Exception {
        change(20, grouped -> ((ObjectNode) grouped.path("dimming")).remove("brightness"));
        noBrightness(step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), ON));
    }

    @Test
    void aGroupTheBridgeSaysNothingAboutIsNotRefusedAsUndimmable() throws Exception {
        change(20, grouped -> {
            grouped.remove("dimming");
            grouped.remove("on");
        });
        putAnswers(FakeBridge.json(200, HueRig.OK));
        assertThat(step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), null))
            .isEqualTo(new Outcome.Succeeded(false, null));
    }

    @Test
    void aStepOnAGroupWithNoGroupedLightFailsAsUnknownWithNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(20)));
        assertThat(problem(step(Fx.ROOM_1, new BrightnessStepSpec(UP, 5, null), ON)).type())
            .isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }
}
