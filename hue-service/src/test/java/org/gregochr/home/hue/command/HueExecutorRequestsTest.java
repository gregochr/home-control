package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.hue.bridge.FakeBridge;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

/** The exact PUT the executor makes for each command, and the commands it refuses before making any. */
class HueExecutorRequestsTest extends ExecutorTestBase {

    @Test
    void onPutsOnWithTheTransitionToTheGroupsGroupedLight() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        assertThat(run(Fx.ROOM_1, new OnSpec(400), ON)).isEqualTo(new Outcome.Succeeded(false, null));
        FakeBridge.Recorded request = onlyRequest();
        assertThat(request.method()).isEqualTo("PUT");
        assertThat(request.path()).isEqualTo(HueRig.groupedPath(20));
        assertThat(request.body()).isEqualTo("{\"on\":{\"on\":true},\"dynamics\":{\"duration\":400}}");
    }

    @Test
    void onWithNoTransitionPutsNoDuration() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        run(Fx.ZONE_A, new OnSpec(null), ON);
        assertThat(onlyRequest().path()).isEqualTo(HueRig.groupedPath(21));
        assertThat(onlyRequest().body()).isEqualTo("{\"on\":{\"on\":true}}");
    }

    @Test
    void offPutsOff() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        run(Fx.ZONE_B, new OffSpec(0), OFF);
        assertThat(onlyRequest().path()).isEqualTo(HueRig.groupedPath(22));
        assertThat(onlyRequest().body()).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":0}}");
    }

    @Test
    void aToggleToOffPutsOffAndAToggleToOnPutsOn() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new ToggleSpec(null), OFF);
        run(Fx.ROOM_1, new ToggleSpec(1000), ON);
        List<FakeBridge.Recorded> requests = rig.kit.fake().requests();
        assertThat(requests.get(0).body()).isEqualTo("{\"on\":{\"on\":false}}");
        assertThat(requests.get(1).body()).isEqualTo("{\"on\":{\"on\":true},\"dynamics\":{\"duration\":1000}}");
    }

    @Test
    void lightPutsBrightnessAndMirekAndImpliesOn() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new LightSpec(null, 40.5, 300, 2000), null);
        run(Fx.ROOM_1, new LightSpec(null, 10.0, null, null), null);
        run(Fx.ROOM_1, new LightSpec(true, null, null, null), null);
        List<FakeBridge.Recorded> requests = rig.kit.fake().requests();
        assertThat(requests.get(0).body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":40.5},"
            + "\"color_temperature\":{\"mirek\":300},\"dynamics\":{\"duration\":2000}}");
        assertThat(requests.get(1).body()).isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":10.0}}");
        assertThat(requests.get(2).body()).isEqualTo("{\"on\":{\"on\":true}}");
    }

    @Test
    void lightWithOnlyAMirekImpliesOnToo() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK));
        run(Fx.ROOM_1, new LightSpec(null, null, 153, null), null);
        assertThat(onlyRequest().body()).isEqualTo("{\"on\":{\"on\":true},\"color_temperature\":{\"mirek\":153}}");
    }

    @Test
    void recallPutsTheActionToTheSceneForEachMode() throws Exception {
        putAnswers(FakeBridge.json(200, HueRig.OK), FakeBridge.json(200, HueRig.OK),
            FakeBridge.json(200, HueRig.OK));
        ResourceKey scene = ResourceKey.of("room_1_scene_1");
        run(Fx.ROOM_1, new RecallSpec(scene, RecallMode.ACTIVE, null, null), null);
        run(Fx.ROOM_1, new RecallSpec(scene, RecallMode.STATIC, 80.0, 1500), null);
        run(Fx.ROOM_1, new RecallSpec(scene, RecallMode.DYNAMIC, null, 500), null);
        List<FakeBridge.Recorded> requests = rig.kit.fake().requests();
        assertThat(requests).allSatisfy(request -> assertThat(request.method()).isEqualTo("PUT"));
        assertThat(requests).extracting(FakeBridge.Recorded::path).containsOnly(HueRig.scenePath(301));
        assertThat(requests.get(0).body()).isEqualTo("{\"recall\":{\"action\":\"active\"}}");
        assertThat(requests.get(1).body()).isEqualTo("{\"recall\":{\"action\":\"static\",\"duration\":1500,"
            + "\"dimming\":{\"brightness\":80.0}}}");
        assertThat(requests.get(2).body()).isEqualTo("{\"recall\":{\"action\":\"dynamic_palette\",\"duration\":500}}");
    }

    @Test
    void aRecallOfASceneOfAnotherGroupFailsAsUnknownWithNoCall() throws Exception {
        Outcome outcome = run(Fx.ZONE_A, new RecallSpec(ResourceKey.of("room_1_scene_1"), RecallMode.ACTIVE, null,
            null), null);
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aRecallOfAnUnknownSceneFailsAsUnknownWithNoCall() throws Exception {
        Outcome outcome = run(Fx.ROOM_1, new RecallSpec(ResourceKey.of("nope"), RecallMode.ACTIVE, null, null),
            null);
        assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aGroupThatIsNoLongerInTheCatalogueFailsAsUnknownWithNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(11)));
        assertThat(problem(run(Fx.ZONE_A, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void aGroupWithNoGroupedLightFailsAsUnknownWithNoCall() throws Exception {
        rig.service.cacheChanged(Fx.changed(Fx.remove(20)));
        assertThat(problem(run(Fx.ROOM_1, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
        assertThat(rig.kit.fake().requests()).isEmpty();
    }

    @Test
    void theHomeIsNotAGroup() throws Exception {
        assertThat(problem(run(HueKinds.HOME, new OnSpec(null), ON)).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
    }
}
