package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.hue.bridge.CacheView;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ObjectNode;

/**
 * Details of the catalogue and what is built from it that a whole-fixture test passes over: the order of each list,
 * exactly which capabilities a light has, which scenes count as active, what the API body carries and what the home
 * state says about the home light.
 */
class CatalogueDetailsTest {

    private static final ResourceId LIGHT = HueKinds.group(HueKinds.LIGHTS, ResourceKey.of("zone_a"));

    // ---- Catalogue.group ----

    @Test
    void aResourceOfAnotherKindIsNeverAGroupEvenWhenItsKeyIsAZonesKey() {
        Catalogue catalogue = Fx.catalogue();

        assertThat(catalogue.group(LIGHT)).isEmpty();
        assertThat(catalogue.group(Fx.ZONE_A)).isPresent();
        assertThat(catalogue.group(Fx.group(HueKinds.ZONES, "room_1"))).isEmpty();
        assertThat(catalogue.group(Fx.group(HueKinds.ROOMS, "zone_a"))).isEmpty();
    }

    // ---- CatalogueBuilder ----

    @Test
    void aLightHasExactlyTheCapabilitiesItHas() {
        Catalogue catalogue = Fx.catalogue();

        assertThat(catalogue.lights().get(0).capabilities()).containsExactly("dimming");
    }

    @Test
    void eachCapabilityIsListedOnlyWhenItsOwnPartIsThere() {
        for (String part : List.of("color_temperature", "color", "gradient", "effects")) {
            CacheView view = Fx.changed(data -> {
                ObjectNode light = Fx.find(data, 100);
                switch (part) {
                    case "color_temperature" -> {
                        ObjectNode temperature = light.putObject("color_temperature");
                        temperature.put("mirek", 300).put("mirek_valid", true);
                        temperature.putObject("mirek_schema").put("mirek_minimum", 153).put("mirek_maximum", 500);
                    }
                    case "color" -> light.putObject("color").putObject("xy").put("x", 0.1).put("y", 0.2);
                    case "gradient" -> light.putObject("gradient").put("mode", "interpolated_palette")
                        .putArray("points");
                    default -> light.putObject("effects").put("status", "no_effect").putArray("status_values")
                        .add("candle");
                }
            });

            assertThat(CatalogueBuilder.build(view, Pins.NONE).lights().get(0).capabilities())
                .as("a light with only %s besides dimming", part).hasSize(2).contains("dimming");
        }
    }

    @Test
    void aLightWithNoDimmingHasNoDimmingCapability() {
        CacheView view = Fx.changed(data -> Fx.find(data, 100).remove("dimming"));

        assertThat(CatalogueBuilder.build(view, Pins.NONE).lights().get(0).capabilities()).isEmpty();
    }

    @Test
    void lightsAreSortedByKeyWhateverOrderTheBridgeListsThem() {
        CacheView view = Fx.changed(data -> {
            Fx.rename(100, "Zeta").accept(data);
            Fx.rename(101, "Alpha").accept(data);
        });

        assertThat(CatalogueBuilder.build(view, Pins.NONE).lights()).extracting(light -> light.key().value())
            .isSorted().startsWith("alpha", "light_3");
    }

    @Test
    void theUnresolvedListIsSortedByKindWhateverOrderTheyWereFoundIn() {
        // A room is resolved before the lights and the scenes, so the order found is rooms, lights, scenes.
        CacheView view = Fx.changed(data -> {
            Fx.rename(10, "!!!").accept(data);
            Fx.rename(100, "!!!").accept(data);
        });

        List<String> kinds = CatalogueBuilder.build(view, Pins.NONE).unresolved().stream()
            .map(Catalogue.Unresolved::kind).distinct().toList();

        assertThat(kinds).containsExactly("lights", "rooms", "scenes");
    }

    // ---- StateProjector ----

    private static GroupState room(CacheView view) {
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);
        return StateProjector.group(catalogue.group(Fx.ROOM_1).orElseThrow(), catalogue, view, Known.of(true), true,
            null);
    }

    private static CacheView withRoomScenes(Consumer<ObjectNode> first,
            Consumer<ObjectNode> second) {
        return Fx.changed(data -> {
            first.accept(Fx.find(data, 301));
            second.accept(Fx.find(data, 302));
        });
    }

    private static void setActive(ObjectNode scene, String active) {
        ((ObjectNode) scene.path("status")).put("active", active);
    }

    @Test
    void aStatusWithNoActiveValueIsNotActive() {
        CacheView view = withRoomScenes(scene -> scene.putObject("status"), scene -> setActive(scene, "inactive"));

        assertThat(room(view).activeScene()).isNull();
    }

    @Test
    void aSceneOfAnotherGroupIsNotThisGroupsActiveScene() {
        CacheView view = withRoomScenes(scene -> setActive(scene, "inactive"), scene -> setActive(scene, "inactive"));
        // Scene 303 belongs to another group (a zone); it is active, and the room has none of its own.
        CacheView other = Fx.changed(data -> {
            setActive(Fx.find(data, 301), "inactive");
            setActive(Fx.find(data, 302), "inactive");
            setActive(Fx.find(data, 308), "static");
        });

        assertThat(room(view).activeScene()).isNull();
        assertThat(room(other).activeScene()).isNull();
    }

    @Test
    void aSceneWithNoGroupIsSkippedNotACrash() {
        CacheView view = Fx.changed(data -> {
            setActive(Fx.find(data, 302), "inactive");
            Fx.find(data, 301).remove("group");
        });

        assertThat(room(view).activeScene()).isNull();
    }

    @Test
    void theHomeStateSaysWhetherTheHomeLightIsOnOrOff() {
        for (boolean on : new boolean[] {true, false}) {
            CacheView view = Fx.changed(data -> ((ObjectNode) Fx.find(data, 24).path("on")).put("on", on));
            Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);

            assertThat(StateProjector.home(catalogue, view, Known.of(true), Known.of(false), Known.of(false), true)
                .on())
                .isEqualTo(on);
        }
    }

    // ---- CatalogueBody ----

    @Test
    void theBodyCarriesEveryKindWithItsFields() {
        Catalogue catalogue = Fx.catalogue();

        CatalogueBody body = CatalogueBody.of(catalogue);

        assertThat(body.rooms()).hasSize(1);
        assertThat(body.rooms().get(0)).isEqualTo(new CatalogueBody.GroupBody("room_1", HueIds.of(Fx.id(10)), "Room 1",
            List.of("light_1", "light_2", "light_3", "light_4"), false));
        assertThat(body.zones()).extracting(CatalogueBody.GroupBody::key).containsExactly("zone_a", "zone_b",
            "zone_c");
        Catalogue.SceneEntry scene = catalogue.scene(ResourceKey.of("zone_a_scene_8")).orElseThrow();
        assertThat(body.scenes()).hasSize(19);
        assertThat(body.scenes()).contains(new CatalogueBody.SceneBody("zone_a_scene_8", scene.id(), "Scene 8",
            "zones/zone_a", 58.0, false));
        assertThat(body.lights()).hasSize(6);
        CatalogueBody.LightBody light = body.lights().get(0);
        assertThat(light.key()).isEqualTo("light_1");
        assertThat(light.id()).isEqualTo(HueIds.of(Fx.id(100)));
        assertThat(light.name()).isEqualTo("Light 1");
        assertThat(light.rooms()).containsExactly("rooms/room_1");
        assertThat(light.zones()).containsExactly("zones/zone_a");
        assertThat(light.capabilities()).containsExactly("dimming");
        assertThat(body.unresolved()).isEmpty();
    }

    @Test
    void theBodyListsWhatHasNoKeyWithItsReasonAndPinnedKey() {
        CacheView view = Fx.changed(Fx.rename(100, "!!!"));
        Catalogue catalogue = CatalogueBuilder.build(view, Pins.NONE);

        CatalogueBody body = CatalogueBody.of(catalogue);

        assertThat(body.unresolved()).containsExactly(new CatalogueBody.UnresolvedBody("lights", HueIds.of(Fx.id(100)),
            "no-key", null));
        assertThat(body.lights()).hasSize(5);
    }
}
