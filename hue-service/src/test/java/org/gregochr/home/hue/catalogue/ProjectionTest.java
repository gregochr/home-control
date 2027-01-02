package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.GoneState;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class ProjectionTest {

    private static final HueFamilyProjection PROJECTION = new HueFamilyProjection();

    @Test
    void lightingIsReadFromAGroupState() {
        Object reported = PROJECTION.reported(new GroupState("id", true, true, 40.0, null, "room_1_scene_1", null),
            HueFamilyProjection.LIGHTING);
        assertThat(reported).isEqualTo(new Lighting(true, 40.0, null, "room_1_scene_1"));
    }

    @Test
    void allOffIsReadFromTheHomeStateWhenItsOnIsKnown() {
        assertThat(PROJECTION.reported(new HomeState("id", true, false, false, false, List.of()),
            HueFamilyProjection.ALL_OFF)).isEqualTo(Lighting.ofOn(false));
        assertThat(PROJECTION.reported(new HomeState("id", true, false, false, true, List.of()),
            HueFamilyProjection.ALL_OFF)).isEqualTo(Lighting.ofOn(true));
        assertThat(PROJECTION.reported(new HomeState("id", true, false, false, null, List.of()),
            HueFamilyProjection.ALL_OFF)).isNull();
    }

    @Test
    void aFamilyReadsOnlyItsOwnKindOfState() {
        assertThat(PROJECTION.reported(new HomeState("id", true, false, false, true, List.of()),
            HueFamilyProjection.LIGHTING)).isNull();
        assertThat(PROJECTION.reported(new GroupState("id", true, true, 1.0, null, null, null),
            HueFamilyProjection.ALL_OFF))
            .isNull();
        assertThat(PROJECTION.reported(GoneState.of("id"), HueFamilyProjection.LIGHTING)).isNull();
        assertThat(PROJECTION.reported("other", HueFamilyProjection.LIGHTING)).isNull();
    }

    @Test
    void aTargetWithOnlyOnIsSettledWhenOnMatches() {
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, Lighting.ofOn(true),
            new Lighting(true, 10.0, null, null))).isTrue();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, Lighting.ofOn(true),
            new Lighting(false, 10.0, null, null))).isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, Lighting.ofOn(false),
            new Lighting(null, null, null, null))).isFalse();
    }

    @Test
    void brightnessMustBeWithinHalfAPointAndIsIgnoredWhenNotWanted() {
        Lighting want = new Lighting(true, 50.0, null, null);
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, want, new Lighting(true, 50.5, null, null)))
            .isTrue();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, want, new Lighting(true, 49.5, null, null)))
            .isTrue();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, want, new Lighting(true, 50.51, null, null)))
            .isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, want, new Lighting(true, 49.49, null, null)))
            .isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, want, new Lighting(true, null, null, null)))
            .isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(null, 50.0, null, null),
            new Lighting(false, 50.0, null, null))).isTrue();
    }

    @Test
    void theActiveSceneIsNeverPartOfSettling() {
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(true, null, null, "a"),
            new Lighting(true, null, null, "b"))).isTrue();
    }

    @Test
    void aTargetThatConstrainsNothingNeverSettles() {
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, Lighting.EMPTY,
            new Lighting(true, 1.0, null, null))).isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, null, new Lighting(true, 1.0, null, null)))
            .isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(null, null, null, "x"),
            new Lighting(true, 1.0, null, "x"))).isFalse();
    }

    @Test
    void anUnknownReportedStateNeverSettles() {
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, Lighting.ofOn(true), null)).isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, Lighting.ofOn(true), "x")).isFalse();
    }

    @Test
    void theFamiliesAreNamedLightingAndAllOff() {
        assertThat(HueFamilyProjection.LIGHTING.name()).isEqualTo("lighting");
        assertThat(HueFamilyProjection.ALL_OFF.name()).isEqualTo("all-off");
    }

    // ---- state from the cache ----

    private static GroupState room(CacheView view) {
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        return StateProjector.group(catalogue.group(Fx.ROOM_1).orElseThrow(), catalogue, view, Known.of(true), true,
            null);
    }

    @Test
    void aGroupStateCarriesItsIdOnlineOnAndBrightness() {
        GroupState state = room(Fx.view());
        assertThat(state.id()).isEqualTo(HueIds.of(Fx.id(10)));
        assertThat(state.online()).isTrue();
        assertThat(state.on()).isTrue();
        assertThat(state.brightness()).isEqualTo(60.0);
    }

    @Test
    void twoActiveScenesInAGroupGiveNoActiveScene() {
        assertThat(room(Fx.view()).activeScene()).isNull();
    }

    @Test
    void oneActiveSceneIsReportedByItsKey() {
        CacheView view = Fx.changed(data -> ((ObjectNode) Fx.find(data, 302).path("status")).put("active", "inactive"));
        assertThat(room(view).activeScene()).isEqualTo("room_1_scene_1");
    }

    @Test
    void anActiveSceneWithNoKeyIsNotReported() {
        CacheView view = Fx.changed(data -> {
            ((ObjectNode) Fx.find(data, 302).path("status")).put("active", "inactive");
            ((ObjectNode) Fx.find(data, 301).path("metadata")).put("name", "!!!");
        });
        assertThat(room(view).activeScene()).isNull();
    }

    @Test
    void aKeyedActiveSceneIsReportedEvenWhenAnUnresolvedSceneIsActiveToo() {
        CacheView view = Fx.changed(data -> ((ObjectNode) Fx.find(data, 301).path("metadata")).put("name", "!!!"));
        assertThat(room(view).activeScene()).isEqualTo("room_1_scene_2");
    }

    @Test
    void aSceneWithNoStatusIsNotActive() {
        CacheView view = Fx.changed(data -> {
            ((ObjectNode) Fx.find(data, 302).path("status")).put("active", "inactive");
            Fx.find(data, 301).remove("status");
        });
        assertThat(room(view).activeScene()).isNull();
    }

    @Test
    void brightnessIsRoundedToTwoDecimalPlaces() {
        CacheView view = Fx.changed(data -> ((ObjectNode) Fx.find(data, 20).path("dimming")).put("brightness",
            33.335));
        assertThat(room(view).brightness()).isEqualTo(33.34);
        assertThat(StateProjector.round(null)).isNull();
    }

    /** Gives a fixture light a colour temperature and switches it on or off. */
    private static Consumer<ArrayNode> light(int number, boolean on, Integer mirek, boolean valid) {
        return data -> {
            ObjectNode light = Fx.find(data, number);
            ((ObjectNode) light.path("on")).put("on", on);
            ObjectNode temperature = light.putObject("color_temperature");
            temperature.put("mirek", mirek);
            temperature.put("mirek_valid", valid);
        };
    }

    @Test
    void aGroupWithNoLitLightThatShowsAMirekReportsNone() {
        assertThat(room(Fx.view()).mirek()).isNull();
    }

    @Test
    void mirekIsTheMeanOfTheLitLightsThatShowOne() {
        assertThat(room(Fx.changed(light(100, true, 300, true))).mirek()).isEqualTo(300);
        assertThat(room(Fx.changed(light(100, true, 300, true).andThen(light(101, true, 400, true)))).mirek())
            .isEqualTo(350);
    }

    @Test
    void aMeanThatEndsInAHalfRoundsUp() {
        CacheView view = Fx.changed(light(100, true, 300, true).andThen(light(101, true, 367, true)));
        assertThat(room(view).mirek()).isEqualTo(334);
    }

    @Test
    void aMeanBelowAHalfRoundsDown() {
        CacheView view = Fx.changed(light(100, true, 300, true).andThen(light(101, true, 300, true))
            .andThen(light(102, true, 301, true)));
        assertThat(room(view).mirek()).isEqualTo(300);
    }

    @Test
    void anUnlitLightIsLeftOutOfTheMean() {
        CacheView view = Fx.changed(light(100, true, 300, true).andThen(light(101, false, 500, true)));
        assertThat(room(view).mirek()).isEqualTo(300);
    }

    @Test
    void aLightInXyModeIsLeftOutOfTheMean() {
        CacheView view = Fx.changed(light(100, true, 300, true).andThen(light(101, true, 500, false)));
        assertThat(room(view).mirek()).isEqualTo(300);
    }

    @Test
    void aLitLightWithValidMirekButNoValueIsLeftOutOfTheMean() {
        CacheView view = Fx.changed(light(100, true, 300, true).andThen(light(101, true, null, true)));
        assertThat(room(view).mirek()).isEqualTo(300);
    }

    @Test
    void aLightsMirekOutsideTheGroupIsLeftOutOfTheMean() {
        assertThat(room(Fx.changed(light(104, true, 300, true))).mirek()).isNull();
    }

    @Test
    void aLightWithNoOnStateIsLeftOutOfTheMean() {
        CacheView view = Fx.changed(light(100, true, 300, true).andThen(data -> Fx.find(data, 100).remove("on")));
        assertThat(room(view).mirek()).isNull();
    }

    @Test
    void theGroupsReportedLightingCarriesMirekButItNeverDecidesWhetherACommandSettled() {
        GroupState group = room(Fx.changed(light(100, true, 300, true)));
        Lighting reported = (Lighting) PROJECTION.reported(group, HueFamilyProjection.LIGHTING);
        assertThat(reported.mirek()).isEqualTo(300);
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(true, null, 450, null), reported))
            .isTrue();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(true, 50.0, 450, null),
            new Lighting(true, 50.0, 300, null))).isTrue();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(true, 50.0, 450, null),
            new Lighting(true, 60.0, 450, null))).isFalse();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(true, null, 450, null),
            new Lighting(true, null, null, null))).isTrue();
        assertThat(PROJECTION.settledBy(HueFamilyProjection.LIGHTING, new Lighting(null, null, 450, null),
            new Lighting(true, null, 450, null))).isFalse();
    }

    @Test
    void aGroupWithNoGroupedLightHasNoOnOrBrightness() {
        CacheView view = Fx.changed(Fx.remove(20));
        GroupState state = room(view);
        assertThat(state.on()).isNull();
        assertThat(state.brightness()).isNull();
    }

    @Test
    void aGroupedLightWithNoOnOrDimmingGivesNone() {
        CacheView view = Fx.changed(data -> {
            Fx.find(data, 20).remove("on");
            Fx.find(data, 20).remove("dimming");
        });
        GroupState state = room(view);
        assertThat(state.on()).isNull();
        assertThat(state.brightness()).isNull();
    }

    @Test
    void theHomeStateHasTheHashedBridgeIdTheHomeOnAndTheSortedUnresolvedLabels() {
        CacheView view = Fx.changed(data -> {
            Fx.rename(100, "!!!").accept(data);
            Fx.rename(301, "!!!").accept(data);
            Fx.rename(302, "!!!").accept(data);
        });
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        HomeState home = StateProjector.home(catalogue, view, Known.of(true),
            Known.of(true), Known.of(false), true);
        assertThat(home.id()).isEqualTo(HueIds.of(Fx.id(1)));
        assertThat(home.online()).isTrue();
        assertThat(home.tlsFailed()).isTrue();
        assertThat(home.on()).isNotNull();
        assertThat(home.unresolved()).hasSize(3).isSorted()
            .allMatch(label -> label.matches("(lights|scenes)/[0-9a-f]{16}"));
    }

    @Test
    void theHomeStateCarriesTheKeyRejectedFlagApartFromTheTlsFlag() {
        HomeState refused = StateProjector.home(Catalogue.EMPTY, CacheView.empty(), Known.of(true),
            Known.of(false), Known.of(true), true);
        assertThat(refused.keyRejected()).isTrue();
        assertThat(refused.tlsFailed()).isFalse();
        HomeState failed = StateProjector.home(Catalogue.EMPTY, CacheView.empty(), Known.of(true),
            Known.of(true), Known.of(false), true);
        assertThat(failed.keyRejected()).isFalse();
        assertThat(failed.tlsFailed()).isTrue();
        assertThat(HomeState.initial().keyRejected()).isFalse();
    }

    @Test
    void theHomeStateOfAnEmptyViewHasNoIdOrOn() {
        HomeState home = StateProjector.home(Catalogue.EMPTY, CacheView.empty(), Known.of(false), Known.of(false),
            Known.of(false), true);
        assertThat(home.id()).isNull();
        assertThat(home.on()).isNull();
        assertThat(home.unresolved()).isEmpty();
    }

    @Test
    void aDuplicateUnresolvedLabelIsListedOnce() {
        Catalogue catalogue = new Catalogue(List.of(), List.of(), List.of(), List.of(), List.of(
            new Catalogue.Unresolved("rooms", "a", "collision", null),
            new Catalogue.Unresolved("rooms", "a", "no-key", null)), OverlapMap.NONE, null);
        assertThat(StateProjector.home(catalogue, CacheView.empty(), Known.of(true), Known.of(false),
            Known.of(false), true).unresolved())
            .containsExactly("rooms/a");
    }

    // ---- overlaps ----

    @Test
    void aGroupOverlapsHomeAndEveryGroupThatSharesALight() {
        OverlapMap overlap = Fx.catalogue().overlap();
        assertThat(overlap.of(Fx.ROOM_1)).containsExactlyInAnyOrder(HueKinds.HOME, Fx.ZONE_A, Fx.ZONE_B);
        assertThat(overlap.of(Fx.ZONE_A)).containsExactlyInAnyOrder(HueKinds.HOME, Fx.ROOM_1, Fx.ZONE_C);
        assertThat(overlap.of(Fx.ZONE_B)).containsExactlyInAnyOrder(HueKinds.HOME, Fx.ROOM_1, Fx.ZONE_C);
        assertThat(overlap.of(Fx.ZONE_C)).containsExactlyInAnyOrder(HueKinds.HOME, Fx.ZONE_A, Fx.ZONE_B);
    }

    @Test
    void aGroupDoesNotOverlapItself() {
        assertThat(Fx.catalogue().overlap().of(Fx.ROOM_1)).doesNotContain(Fx.ROOM_1);
    }

    @Test
    void homeOverlapsEveryGroupAndNotItself() {
        assertThat(Fx.catalogue().overlap().of(HueKinds.HOME)).containsExactlyInAnyOrder(Fx.ROOM_1, Fx.ZONE_A,
            Fx.ZONE_B, Fx.ZONE_C);
    }

    @Test
    void aGroupWithNoSharedLightOverlapsOnlyHome() {
        Catalogue.Group one = new Catalogue.Group(HueKinds.ROOMS, org.gregochr.home.platform.core.ResourceKey.of("a"),
            "i", "h", "A", "g", Set.of("l1"), List.of(), false);
        Catalogue.Group two = new Catalogue.Group(HueKinds.ROOMS, org.gregochr.home.platform.core.ResourceKey.of("b"),
            "j", "k", "B", "g", Set.of("l2"), List.of(), false);
        OverlapMap overlap = OverlapMap.of(List.of(one, two));
        assertThat(overlap.of(one.resource())).containsExactly(HueKinds.HOME);
    }

    @Test
    void anUnknownResourceOverlapsNothing() {
        assertThat(OverlapMap.NONE.of(Fx.ROOM_1)).isEmpty();
        assertThat(Fx.catalogue().overlap().of(Fx.group(HueKinds.ROOMS, "nowhere"))).isEmpty();
    }

    @Test
    void theOverlapMapIsImmutable() {
        Map<ResourceId, Set<ResourceId>> source = new java.util.HashMap<>();
        OverlapMap overlap = new OverlapMap(source, Set.of());
        source.put(Fx.ROOM_1, Set.of(Fx.ZONE_A));
        assertThat(overlap.of(Fx.ROOM_1)).isEmpty();
    }
}
