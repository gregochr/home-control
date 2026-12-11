package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.util.List;
import java.util.Map;

import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

class CatalogueBuilderTest {

    private static List<String> keys(List<Catalogue.Group> groups) {
        return groups.stream().map(group -> group.key().value()).toList();
    }

    @Test
    void theFixtureGivesOneRoomThreeZonesNineteenScenesAndSixLightsWithDerivedKeys() {
        Catalogue catalogue = Fx.catalogue();
        assertThat(keys(catalogue.rooms())).containsExactly("room_1");
        assertThat(keys(catalogue.zones())).containsExactly("zone_a", "zone_b", "zone_c");
        assertThat(catalogue.scenes()).hasSize(19);
        assertThat(catalogue.scenes().get(0).key().value()).isEqualTo("room_1_scene_1");
        assertThat(catalogue.scenes().stream().map(scene -> scene.key().value())).contains("zone_a_scene_8",
            "zone_b_scene_13", "zone_c_scene_19");
        assertThat(catalogue.lights().stream().map(light -> light.key().value()))
            .containsExactly("light_1", "light_2", "light_3", "light_4", "light_5", "light_6");
        assertThat(catalogue.unresolved()).isEmpty();
    }

    @Test
    void everyEntryIsSortedByKey() {
        Catalogue catalogue = Fx.catalogue();
        List<String> sceneKeys = catalogue.scenes().stream().map(scene -> scene.key().value()).toList();
        assertThat(sceneKeys).isSorted();
    }

    @Test
    void aGroupHasAnIdThatIsAHashOfTheHueIdAndItsGroupedLight() {
        Catalogue.Group room = Fx.catalogue().group(Fx.ROOM_1).orElseThrow();
        assertThat(room.id()).isEqualTo(HueIds.of(Fx.id(10)));
        assertThat(room.hueId()).isEqualTo(Fx.id(10));
        assertThat(room.groupedLightId()).isEqualTo(Fx.id(20));
        assertThat(room.name()).isEqualTo("Room 1");
        assertThat(room.lights()).containsExactly("light_1", "light_2", "light_3", "light_4");
        assertThat(room.resource()).isEqualTo(Fx.ROOM_1);
    }

    @Test
    void theHomeGroupedLightIsFound() {
        assertThat(Fx.catalogue().homeGroupedLightId()).isEqualTo(Fx.id(24));
    }

    @Test
    void aSceneKnowsItsGroupAndItsLevelIsTheMeanBrightnessOfItsActions() {
        Catalogue.SceneEntry scene = Fx.catalogue().scene(ResourceKey.of("zone_a_scene_8")).orElseThrow();
        assertThat(scene.group()).isEqualTo(Fx.ZONE_A);
        assertThat(scene.level()).isEqualTo(58.0);
        assertThat(scene.name()).isEqualTo("Scene 8");
        assertThat(scene.hueId()).isEqualTo(Fx.id(308));
        assertThat(scene.id()).isEqualTo(HueIds.of(Fx.id(308)));
    }

    @Test
    void aLightKnowsItsGroupsAndCapabilities() {
        Catalogue.LightEntry light = Fx.catalogue().lights().get(0);
        assertThat(light.key().value()).isEqualTo("light_1");
        assertThat(light.groups()).containsExactly(Fx.ROOM_1, Fx.ZONE_A);
        assertThat(light.capabilities()).contains("dimming");
        assertThat(light.name()).isEqualTo("Light 1");
    }

    @Test
    void theCapabilitiesAreInAFixedOrder() {
        CacheView view = Fx.changed(data -> {
            ObjectNode light = Fx.find(data, 100);
            ObjectNode temperature = light.putObject("color_temperature");
            temperature.put("mirek", 300).put("mirek_valid", true);
            temperature.putObject("mirek_schema").put("mirek_minimum", 153).put("mirek_maximum", 500);
            ObjectNode xy = light.putObject("color").putObject("xy");
            xy.put("x", 0.1).put("y", 0.2);
            light.putObject("gradient").put("mode", "interpolated_palette").putArray("points");
            light.putObject("effects").put("status", "no_effect").putArray("status_values").add("candle");
        });
        Catalogue.LightEntry light = CatalogueBuilder.build(view, Pins.NONE).lights().get(0);
        assertThat(light.capabilities()).containsExactly("dimming", "colour_temperature", "colour", "gradient",
            "effects");
    }

    @Test
    void aSceneWithNoGroupIsUnresolvedWithNoGroup() {
        CacheView view = Fx.changed(data -> {
            ObjectNode scene = Fx.find(data, 301);
            scene.remove("group");
        });
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        assertThat(catalogue.scenes()).hasSize(18);
        assertThat(catalogue.unresolved()).containsExactly(
            new Catalogue.Unresolved("scenes", HueIds.of(Fx.id(301)), "no-group", null));
    }

    @Test
    void aSceneOfAnUnknownGroupIsUnresolvedWithNoGroup() {
        CacheView view = Fx.changed(Fx.remove(11));
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        assertThat(keys(catalogue.zones())).containsExactly("zone_b", "zone_c");
        assertThat(catalogue.unresolved()).hasSize(5).allSatisfy(entry -> {
            assertThat(entry.kind()).isEqualTo("scenes");
            assertThat(entry.reason()).isEqualTo("no-group");
        });
    }

    @Test
    void twoNamesThatMakeTheSameKeyBothCollideAndNeitherGetsOne() {
        CacheView view = Fx.changed(Fx.rename(12, "zone a"));
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        assertThat(keys(catalogue.zones())).containsExactly("zone_c");
        assertThat(catalogue.unresolved().stream().filter(entry -> entry.kind().equals("zones")))
            .extracting(Catalogue.Unresolved::reason).containsExactly("collision", "collision");
        assertThat(catalogue.scenes().stream().map(scene -> scene.key().value()))
            .noneMatch(key -> key.startsWith("zone_a_") || key.startsWith("zone_b_"));
    }

    @Test
    void aNameThatMakesNoKeyIsUnresolvedWithNoKey() {
        CacheView view = Fx.changed(Fx.rename(100, "!!!"));
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        assertThat(catalogue.lights()).hasSize(5);
        assertThat(catalogue.unresolved()).containsExactly(
            new Catalogue.Unresolved("lights", HueIds.of(Fx.id(100)), "no-key", null));
        assertThat(catalogue.group(Fx.ROOM_1).orElseThrow().lights()).containsExactly("light_2", "light_3",
            "light_4");
    }

    @Test
    void aSceneNameThatMakesNoKeyIsUnresolvedWithNoKey() {
        CacheView view = Fx.changed(Fx.rename(301, "***"));
        assertThat(CatalogueBuilder.build(view, Pins.NONE).unresolved()).extracting(Catalogue.Unresolved::reason)
            .containsExactly("no-key");
    }

    @Test
    void scenesInTheSameGroupWithTheSameNameCollide() {
        CacheView view = Fx.changed(Fx.rename(302, "Scene 1"));
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        assertThat(catalogue.scenes()).hasSize(17);
        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::reason).containsExactly("collision",
            "collision");
    }

    @Test
    void aPinWinsOverTheDerivedKeyAndFreesTheOldOne() {
        Pins pins = new Pins(Map.of("lounge", HueIds.of(Fx.id(10))), Map.of(), Map.of(), Map.of());
        Catalogue catalogue = CatalogueBuilder.build(Fx.view(), pins);
        assertThat(keys(catalogue.rooms())).containsExactly("lounge");
        assertThat(catalogue.scenes().get(0).key().value()).startsWith("lounge_");
        assertThat(catalogue.unresolved()).isEmpty();
    }

    @Test
    void aPinResolvesACollision() {
        CacheView view = Fx.changed(Fx.rename(12, "zone a"));
        Pins pins = new Pins(Map.of(), Map.of("upstairs", HueIds.of(Fx.id(12))), Map.of(), Map.of());
        Catalogue catalogue = CatalogueBuilder.build(view, pins);
        assertThat(keys(catalogue.zones())).containsExactly("upstairs", "zone_a", "zone_c");
        assertThat(catalogue.unresolved()).isEmpty();
    }

    @Test
    void aPinnedKeyThatAnotherDerivedKeyWouldTakeMakesTheDerivedOneCollide() {
        Pins pins = new Pins(Map.of(), Map.of("zone_a", HueIds.of(Fx.id(12))), Map.of(), Map.of());
        Catalogue catalogue = CatalogueBuilder.build(Fx.view(), pins);
        assertThat(keys(catalogue.zones())).containsExactly("zone_a", "zone_c");
        assertThat(catalogue.zones().get(0).hueId()).isEqualTo(Fx.id(12));
        assertThat(catalogue.unresolved().stream().filter(entry -> entry.kind().equals("zones")))
            .containsExactly(new Catalogue.Unresolved("zones", HueIds.of(Fx.id(11)), "collision", null));
    }

    @Test
    void everyKindSaysWhetherItsKeyCameFromAPin() {
        Pins pins = new Pins(Map.of("lounge", HueIds.of(Fx.id(10))), Map.of("upstairs", HueIds.of(Fx.id(12))),
            Map.of("movie", HueIds.of(Fx.id(308))), Map.of("lamp", HueIds.of(Fx.id(100))));

        Catalogue pinned = CatalogueBuilder.build(Fx.view(), pins);
        Catalogue derived = Fx.catalogue();

        assertThat(pinned.rooms()).extracting(group -> group.key().value(), Catalogue.Group::pinned)
            .containsExactly(tuple("lounge", true));
        assertThat(pinned.zones()).extracting(group -> group.key().value(), Catalogue.Group::pinned)
            .containsExactly(tuple("upstairs", true), tuple("zone_a", false), tuple("zone_c", false));
        assertThat(pinned.scenes()).filteredOn(scene -> scene.key().value().equals("movie")).extracting(
            Catalogue.SceneEntry::pinned).containsExactly(true);
        assertThat(pinned.scenes()).filteredOn(Catalogue.SceneEntry::pinned).hasSize(1);
        assertThat(pinned.lights()).extracting(light -> light.key().value(), Catalogue.LightEntry::pinned)
            .contains(tuple("lamp", true), tuple("light_2", false));
        assertThat(pinned.lights()).filteredOn(Catalogue.LightEntry::pinned).hasSize(1);
        assertThat(derived.rooms()).extracting(Catalogue.Group::pinned).containsOnly(false);
        assertThat(derived.zones()).extracting(Catalogue.Group::pinned).containsOnly(false);
        assertThat(derived.scenes()).extracting(Catalogue.SceneEntry::pinned).containsOnly(false);
        assertThat(derived.lights()).extracting(Catalogue.LightEntry::pinned).containsOnly(false);
    }

    @Test
    void theBodyCarriesPinnedForEveryKind() {
        Pins pins = new Pins(Map.of("lounge", HueIds.of(Fx.id(10))), Map.of("upstairs", HueIds.of(Fx.id(12))),
            Map.of("movie", HueIds.of(Fx.id(308))), Map.of("lamp", HueIds.of(Fx.id(100))));

        CatalogueBody body = CatalogueBody.of(CatalogueBuilder.build(Fx.view(), pins));

        assertThat(body.rooms()).extracting(CatalogueBody.GroupBody::pinned).containsExactly(true);
        assertThat(body.zones()).extracting(CatalogueBody.GroupBody::key, CatalogueBody.GroupBody::pinned)
            .containsExactly(tuple("upstairs", true), tuple("zone_a", false), tuple("zone_c", false));
        assertThat(body.scenes()).filteredOn(CatalogueBody.SceneBody::pinned).extracting(
            CatalogueBody.SceneBody::key).containsExactly("movie");
        assertThat(body.lights()).filteredOn(CatalogueBody.LightBody::pinned).extracting(
            CatalogueBody.LightBody::key).containsExactly("lamp");
    }

    @Test
    void aPinThatEqualsTheDerivedKeyIsPinnedAndTheDerivedKeyOnAnotherEntryIsNot() {
        Pins pins = new Pins(Map.of(), Map.of("zone_a", HueIds.of(Fx.id(12))), Map.of(), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(Fx.view(), pins);

        assertThat(catalogue.zones()).extracting(group -> group.key().value(), Catalogue.Group::pinned)
            .containsExactly(tuple("zone_a", true), tuple("zone_c", false));
    }

    @Test
    void aPinThatMatchesNothingAddsNoPinnedEntry() {
        Pins pins = new Pins(Map.of("attic", "0123456789abcdef"), Map.of(), Map.of(), Map.of());

        Catalogue catalogue = CatalogueBuilder.build(Fx.view(), pins);

        assertThat(catalogue.rooms()).extracting(Catalogue.Group::pinned).containsExactly(false);
        assertThat(catalogue.unresolved()).extracting(Catalogue.Unresolved::reason).containsExactly("pin-unmatched");
    }

    @Test
    void aPinThatMatchesNothingIsReportedWithItsKey() {
        Pins pins = new Pins(Map.of(), Map.of(), Map.of(), Map.of("lamp", "0123456789abcdef"));
        Catalogue catalogue = CatalogueBuilder.build(Fx.view(), pins);
        assertThat(catalogue.unresolved()).containsExactly(
            new Catalogue.Unresolved("lights", "0123456789abcdef", "pin-unmatched", "lamp"));
        assertThat(catalogue.lights()).hasSize(6);
    }

    @Test
    void aScenePinnedToASceneWithNoGroupIsNotAlsoUnmatched() {
        CacheView view = Fx.changed(data -> Fx.find(data, 301).remove("group"));
        Pins pins = new Pins(Map.of(), Map.of(), Map.of("movie", HueIds.of(Fx.id(301))), Map.of());
        assertThat(CatalogueBuilder.build(view, pins).unresolved()).extracting(Catalogue.Unresolved::reason)
            .containsExactly("no-group");
    }

    @Test
    void aSceneKeyThatWouldBeTooLongIsUnresolved() {
        CacheView view = Fx.changed(Fx.rename(301, "x".repeat(30)));
        assertThat(CatalogueBuilder.build(view, Pins.NONE).unresolved()).extracting(Catalogue.Unresolved::reason)
            .containsExactly("no-key");
    }

    @Test
    void aSceneLevelTreatsOffAsZeroAndSkipsActionsWithNoBrightness() {
        CacheView view = Fx.changed(data -> {
            ObjectNode scene = Fx.find(data, 301);
            scene.putArray("actions").addObject().putObject("action").putObject("on").put("on", false);
            scene.withArray("actions").addObject().putObject("action").putObject("dimming").put("brightness", 50.0);
            scene.withArray("actions").addObject().putObject("action").putObject("on").put("on", true);
            scene.withArray("actions").addObject().putObject("target");
        });
        Catalogue.SceneEntry scene = CatalogueBuilder.build(view, Pins.NONE).scene(ResourceKey.of("room_1_scene_1"))
            .orElseThrow();
        assertThat(scene.level()).isEqualTo(25.0);
    }

    @Test
    void aSceneLevelIsRoundedToTwoDecimalPlacesHalfUp() {
        CacheView view = Fx.changed(data -> {
            ObjectNode scene = Fx.find(data, 301);
            scene.putArray("actions").addObject().putObject("action").putObject("dimming").put("brightness", 10.0);
            scene.withArray("actions").addObject().putObject("action").putObject("dimming").put("brightness", 10.0);
            scene.withArray("actions").addObject().putObject("action").putObject("dimming").put("brightness", 10.01);
        });
        assertThat(CatalogueBuilder.build(view, Pins.NONE).scene(ResourceKey.of("room_1_scene_1")).orElseThrow()
            .level()).isEqualTo(10.0);
    }

    @Test
    void aSceneWithNoActionsHasNoLevel() {
        CacheView view = Fx.changed(data -> Fx.find(data, 301).putArray("actions"));
        assertThat(CatalogueBuilder.build(view, Pins.NONE).scene(ResourceKey.of("room_1_scene_1")).orElseThrow()
            .level()).isNull();
    }

    @Test
    void aSceneWithAnActionOfNoActionHasNoLevel() {
        CacheView view = Fx.changed(data -> {
            ObjectNode scene = Fx.find(data, 301);
            scene.putArray("actions").addObject().put("note", "none");
        });
        assertThat(CatalogueBuilder.build(view, Pins.NONE).scene(ResourceKey.of("room_1_scene_1")).orElseThrow()
            .level()).isNull();
    }

    @Test
    void aNameIsCleanedOfControlCharacters() {
        CacheView view = Fx.changed(Fx.rename(10, "Room\u0007 1"));
        assertThat(CatalogueBuilder.build(view, Pins.NONE).rooms().get(0).name()).doesNotContain("\u0007");
    }

    @Test
    void aNameIsCutToSixtyFourCharacters() {
        CacheView view = Fx.changed(Fx.rename(100, "x".repeat(80)));
        Pins pins = new Pins(Map.of(), Map.of(), Map.of(), Map.of("lamp", HueIds.of(Fx.id(100))));
        Catalogue.LightEntry lamp = CatalogueBuilder.build(view, pins).lights().stream()
            .filter(light -> light.key().value().equals("lamp")).findFirst().orElseThrow();
        assertThat(lamp.name()).hasSize(64);
    }

    @Test
    void aMissingNameMakesNoKey() {
        CacheView view = Fx.changed(data -> Fx.find(data, 100).remove("metadata"));
        assertThat(CatalogueBuilder.build(view, Pins.NONE).unresolved()).extracting(Catalogue.Unresolved::reason)
            .containsExactly("no-key");
    }

    @Test
    void anEmptyViewGivesAnEmptyCatalogue() {
        Catalogue catalogue = CatalogueBuilder.build(CacheView.empty(), Pins.NONE);
        assertThat(catalogue.groups()).isEmpty();
        assertThat(catalogue.homeGroupedLightId()).isNull();
    }

    @Test
    void theUnresolvedListIsSortedByKindThenIdThenReason() {
        CacheView view = Fx.changed(data -> {
            Fx.rename(100, "!!!").accept(data);
            Fx.rename(301, "!!!").accept(data);
        });
        assertThat(CatalogueBuilder.build(view, Pins.NONE).unresolved()).extracting(Catalogue.Unresolved::kind)
            .containsExactly("lights", "scenes");
    }
}
