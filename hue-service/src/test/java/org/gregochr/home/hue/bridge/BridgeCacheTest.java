package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

class BridgeCacheTest {

    private BridgeCache cache;

    @BeforeEach
    void readTheFixture() {
        cache = new BridgeCache(FakeIds.BRIDGE_ID);
        assertThat(cache.replace(Fixtures.json(Fixtures.RESOURCES))).isEqualTo(CacheUpdate.REPLACED);
    }

    private static JsonNode json(String text) {
        return BridgeJson.mapper().readTree(text);
    }

    private static CacheEvent update(String text) {
        return new CacheEvent(CacheEvent.Kind.UPDATE, json(text));
    }

    private Light light(String id) {
        return cache.current().lights().stream().filter(light -> light.id().equals(id)).findFirst().orElseThrow();
    }

    @Test
    void theResponseCanBeChangedAfterTheReadWithoutChangingTheCache() {
        JsonNode response = Fixtures.json(Fixtures.RESOURCES);
        BridgeCache own = new BridgeCache(FakeIds.BRIDGE_ID);
        own.replace(response);
        for (JsonNode resource : response.path("data")) {
            if ("light".equals(resource.path("type").asString())) {
                ((ObjectNode) resource).set("metadata", json("{\"name\":\"Hacked\"}"));
            }
        }

        own.apply(List.of(update("{\"type\":\"room\",\"id\":\"" + FakeIds.ROOM_1
            + "\",\"metadata\":{\"name\":\"Renamed\"}}")));

        assertThat(own.current().lights()).extracting(light -> light.metadata().name()).doesNotContain("Hacked");
    }

    @Test
    void anAddedEventCanBeChangedAfterwardsWithoutChangingTheCache() {
        ObjectNode data = (ObjectNode) json("{\"type\":\"room\",\"id\":\"" + FakeIds.scene(1)
            + "\",\"metadata\":{\"name\":\"Added\"}}");
        cache.apply(List.of(new CacheEvent(CacheEvent.Kind.ADD, data)));
        data.set("metadata", json("{\"name\":\"Changed\"}"));

        cache.apply(List.of());

        assertThat(cache.current().rooms()).extracting(room -> room.metadata().name()).contains("Added")
            .doesNotContain("Changed");
    }

    @Test
    void eventsBufferedDuringAResyncAreAppliedAfterTheReplacement() {
        BridgeCache own = new BridgeCache(FakeIds.BRIDGE_ID);
        CacheEvent rename = update("{\"type\":\"room\",\"id\":\"" + FakeIds.ROOM_1
            + "\",\"metadata\":{\"name\":\"Buffered\"}}");

        CacheUpdate result = own.replace(Fixtures.json(Fixtures.RESOURCES), List.of(rename));

        assertThat(result).isEqualTo(CacheUpdate.REPLACED);
        assertThat(own.current().rooms()).extracting(room -> room.metadata().name()).containsExactly("Buffered");
    }

    @Test
    void bufferedEventsAreNotAppliedWhenTheReadIsFromAnotherBridge() {
        BridgeCache other = new BridgeCache("00000000000000aa");
        CacheEvent rename = update("{\"type\":\"room\",\"id\":\"" + FakeIds.ROOM_1
            + "\",\"metadata\":{\"name\":\"Buffered\"}}");

        CacheUpdate result = other.replace(Fixtures.json(Fixtures.RESOURCES), List.of(rename));

        assertThat(result).isEqualTo(CacheUpdate.IDENTITY_MISMATCH);
        assertThat(other.current()).isSameAs(CacheView.empty());
    }

    @Test
    void anEmptyCacheHasNothingAndNoBridge() {
        CacheView empty = new BridgeCache(FakeIds.BRIDGE_ID).current();

        assertThat(empty).isSameAs(CacheView.empty());
        assertThat(empty.rooms()).isEmpty();
        assertThat(empty.zones()).isEmpty();
        assertThat(empty.scenes()).isEmpty();
        assertThat(empty.lights()).isEmpty();
        assertThat(empty.bridge()).isEmpty();
        assertThat(empty.groupedLight(FakeIds.ROOM_1)).isEmpty();
        assertThat(empty.lightsOf(FakeIds.ROOM_1)).isEmpty();
    }

    @Test
    void theFixtureGivesOneRoomThreeZonesNineteenScenesAndSixLights() {
        CacheView view = cache.current();

        assertThat(view.rooms()).extracting(Room::id).containsExactly(FakeIds.ROOM_1);
        assertThat(view.rooms().get(0).metadata().name()).isEqualTo("Room 1");
        assertThat(view.zones()).extracting(Zone::id).containsExactly(FakeIds.ZONE_A, FakeIds.ZONE_B, FakeIds.ZONE_C);
        assertThat(view.scenes()).hasSize(19);
        assertThat(view.lights()).hasSize(6);
        assertThat(view.bridge()).map(BridgeResource::bridgeId).contains(FakeIds.BRIDGE_ID);
    }

    @Test
    void aRoomsChildrenAreDevicesAndAZonesChildrenAreLights() {
        Room room = cache.current().rooms().get(0);
        Zone zoneA = cache.current().zones().get(0);

        assertThat(room.children()).extracting(ResourceRef::rtype).containsOnly("device");
        assertThat(zoneA.children()).extracting(ResourceRef::rtype).containsOnly("light");
    }

    @Test
    void roomMembershipIsResolvedThroughDevicesAndZoneMembershipIsDirect() {
        CacheView view = cache.current();

        assertThat(view.lightsOf(FakeIds.ROOM_1))
            .containsExactlyInAnyOrder(FakeIds.LIGHT_1, FakeIds.LIGHT_2, FakeIds.LIGHT_3, FakeIds.LIGHT_4);
        assertThat(view.lightsOf(FakeIds.ZONE_A)).containsExactlyInAnyOrder(FakeIds.LIGHT_1, FakeIds.LIGHT_5);
        assertThat(view.lightsOf(FakeIds.ZONE_B)).containsExactlyInAnyOrder(FakeIds.LIGHT_4, FakeIds.LIGHT_6);
        assertThat(view.lightsOf(FakeIds.ZONE_C)).containsExactlyInAnyOrder(FakeIds.LIGHT_5, FakeIds.LIGHT_6);
    }

    @Test
    void oneLightIsInBothTheRoomAndAZone() {
        CacheView view = cache.current();

        assertThat(view.lightsOf(FakeIds.ROOM_1)).contains(FakeIds.LIGHT_1);
        assertThat(view.lightsOf(FakeIds.ZONE_A)).contains(FakeIds.LIGHT_1);
    }

    @Test
    void anUnknownGroupHasNoLights() {
        assertThat(cache.current().lightsOf("no-such-group")).isEmpty();
    }

    @Test
    void aGroupedLightIsFoundByItsOwnerForEveryRoomZoneAndTheHome() {
        CacheView view = cache.current();

        assertThat(view.groupedLight(FakeIds.ROOM_1)).map(GroupedLight::id).contains(FakeIds.GROUPED_ROOM_1);
        assertThat(view.groupedLight(FakeIds.ZONE_A)).map(GroupedLight::id).contains(FakeIds.GROUPED_ZONE_A);
        assertThat(view.groupedLight(FakeIds.ZONE_B)).map(GroupedLight::id).contains(FakeIds.GROUPED_ZONE_B);
        assertThat(view.groupedLight(FakeIds.ZONE_C)).map(GroupedLight::id).contains(FakeIds.GROUPED_ZONE_C);
        assertThat(view.groupedLight(FakeIds.HOME)).map(GroupedLight::id).contains(FakeIds.GROUPED_HOME);
        assertThat(view.groupedLight(FakeIds.HOME).orElseThrow().owner().rtype()).isEqualTo("bridge_home");
        assertThat(view.groupedLight("nobody")).isEmpty();
    }

    @Test
    void aGroupedLightHasItsOnAndBrightness() {
        GroupedLight zoneB = cache.current().groupedLight(FakeIds.ZONE_B).orElseThrow();
        GroupedLight zoneC = cache.current().groupedLight(FakeIds.ZONE_C).orElseThrow();

        assertThat(zoneB.on().on()).isFalse();
        assertThat(zoneC.on().on()).isTrue();
        assertThat(zoneC.dimming().brightness()).isEqualTo(55.5);
    }

    @Test
    void aSceneHasItsGroupStatusAndActions() {
        Scene first = cache.current().scenes().stream().filter(scene -> scene.id().equals(FakeIds.scene(1)))
            .findFirst().orElseThrow();
        Scene second = cache.current().scenes().stream().filter(scene -> scene.id().equals(FakeIds.scene(2)))
            .findFirst().orElseThrow();
        Scene third = cache.current().scenes().stream().filter(scene -> scene.id().equals(FakeIds.scene(3)))
            .findFirst().orElseThrow();

        assertThat(first.metadata().name()).isEqualTo("Scene 1");
        assertThat(first.group()).isEqualTo(new ResourceRef(FakeIds.ROOM_1, "room"));
        assertThat(first.status().active()).isEqualTo("static");
        assertThat(second.status().active()).isEqualTo("dynamic_palette");
        assertThat(third.status().active()).isEqualTo("inactive");
        assertThat(first.actions()).hasSize(4);
        assertThat(first.actions().get(0).target().rtype()).isEqualTo("light");
        assertThat(first.actions().get(0).action().on().on()).isTrue();
        assertThat(first.actions().get(0).action().dimming().brightness()).isEqualTo(51.0);
    }

    @Test
    void aDimmableOnlyLightHasNoColourCapabilities() {
        Light light = light(FakeIds.LIGHT_1);

        assertThat(light.dimming().brightness()).isEqualTo(80.0);
        assertThat(light.colorTemperature()).isNull();
        assertThat(light.color()).isNull();
        assertThat(light.gradient()).isNull();
        assertThat(light.effects()).isNull();
    }

    @Test
    void aLightWithAValidColourTemperature() {
        ColorTemperature temperature = light(FakeIds.LIGHT_2).colorTemperature();

        assertThat(temperature.mirekValid()).isTrue();
        assertThat(temperature.mirek()).isEqualTo(366);
        assertThat(temperature.mirekSchema()).isEqualTo(new MirekSchema(153, 454));
    }

    @Test
    void aLightWhoseColourTemperatureIsNotValid() {
        ColorTemperature temperature = light(FakeIds.LIGHT_3).colorTemperature();

        assertThat(temperature.mirekValid()).isFalse();
        assertThat(temperature.mirek()).isNull();
        assertThat(temperature.mirekSchema().mirekMaximum()).isEqualTo(454);
    }

    @Test
    void aLightWithAColour() {
        assertThat(light(FakeIds.LIGHT_4).color().xy()).isEqualTo(new Xy(0.4573, 0.41));
    }

    @Test
    void aGradientLightKeepsOnlyPointsAndMode() {
        Gradient gradient = light(FakeIds.LIGHT_5).gradient();

        assertThat(gradient.mode()).isEqualTo("interpolated_palette");
        assertThat(gradient.points()).hasSize(3);
        assertThat(gradient.points().get(0).path("color").path("xy").path("x").asDouble()).isEqualTo(0.3);
    }

    @Test
    void aLightWithEffectsKeepsTheStatusAndTheEffectValues() {
        Effects effects = light(FakeIds.LIGHT_6).effects();

        assertThat(effects.status()).isEqualTo("no_effect");
        assertThat(effects.effectValues()).containsExactly("no_effect", "candle", "fireplace");
    }

    private static ObjectNode withBridgeId(String bridgeId) {
        ObjectNode response = (ObjectNode) Fixtures.json(Fixtures.RESOURCES).deepCopy();
        response.path("data").forEach(resource -> {
            if ("bridge".equals(resource.path("type").stringValue())) {
                ((ObjectNode) resource).put("bridge_id", bridgeId);
            }
        });
        return response;
    }

    @Test
    void theBridgeIdMayDifferInCase() {
        assertThat(new BridgeCache("00000000000000A0").replace(withBridgeId("00000000000000a0")))
            .isEqualTo(CacheUpdate.REPLACED);
        assertThat(new BridgeCache("00000000000000a0").replace(withBridgeId("00000000000000A0")))
            .isEqualTo(CacheUpdate.REPLACED);
    }

    @Test
    void aReadFromAnotherBridgeIsRefusedAndNothingIsReplaced() {
        BridgeCache fresh = new BridgeCache("00000000000000aa");
        CacheView before = cache.current();

        assertThat(fresh.replace(Fixtures.json(Fixtures.RESOURCES))).isEqualTo(CacheUpdate.IDENTITY_MISMATCH);
        assertThat(fresh.current()).isSameAs(CacheView.empty());
        assertThat(cache.replace(withBridgeId("ffffffffffffffff"))).isEqualTo(CacheUpdate.IDENTITY_MISMATCH);
        assertThat(cache.current()).isSameAs(before);
        assertThat(cache.current().lights()).hasSize(6);
    }

    @Test
    void aReadWithNoBridgeResourceOrNoDataIsAMismatch() {
        BridgeCache empty = new BridgeCache(FakeIds.BRIDGE_ID);

        assertThat(empty.replace(json("{\"data\":[]}"))).isEqualTo(CacheUpdate.IDENTITY_MISMATCH);
        assertThat(empty.replace(json("{}"))).isEqualTo(CacheUpdate.IDENTITY_MISMATCH);
        assertThat(empty.replace(json("{\"data\":[{\"id\":\"x\",\"type\":\"light\"}]}")))
            .isEqualTo(CacheUpdate.IDENTITY_MISMATCH);
    }

    @Test
    void aFullReadReplacesWhatWasThere() {
        JsonNode smaller = json("""
            {"data":[{"id":"b","type":"bridge","bridge_id":"0000000000000000"},
                     {"id":"l1","type":"light","metadata":{"name":"Only"}}]}""");

        assertThat(cache.replace(smaller)).isEqualTo(CacheUpdate.REPLACED);

        assertThat(cache.current().lights()).extracting(Light::id).containsExactly("l1");
        assertThat(cache.current().rooms()).isEmpty();
    }

    @Test
    void typesTheClientDoesNotKeepAreIgnoredAndResourcesWithoutAnIdToo() {
        JsonNode response = json("""
            {"data":[{"id":"b","type":"bridge","bridge_id":"0000000000000000"},
                     {"id":"g","type":"geolocation"},
                     {"type":"light"},
                     {"id":"","type":"light"},
                     {"id":"l1","type":"light"}]}""");

        assertThat(cache.replace(response)).isEqualTo(CacheUpdate.REPLACED);

        assertThat(cache.current().lights()).extracting(Light::id).containsExactly("l1");
    }

    @Test
    void anUpdateWithOnlyDimmingChangesTheBrightnessAndKeepsTheNameAndTheMirekSchema() {
        CacheView before = cache.current();

        CacheView after = cache.apply(List.of(update("""
            {"id":"%s","type":"light","owner":{"rid":"%s","rtype":"device"},"dimming":{"brightness":25.0}}"""
            .formatted(FakeIds.LIGHT_2, FakeIds.DEVICE_2))));

        Light changed = after.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_2)).findFirst().orElseThrow();
        assertThat(changed.dimming().brightness()).isEqualTo(25.0);
        assertThat(changed.metadata().name()).isEqualTo("Light 2");
        assertThat(changed.colorTemperature().mirekSchema()).isEqualTo(new MirekSchema(153, 454));
        assertThat(changed.colorTemperature().mirek()).isEqualTo(366);
        assertThat(changed.on().on()).isFalse();
        assertThat(before.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_2)).findFirst().orElseThrow()
            .dimming().brightness()).isEqualTo(79.0);
    }

    @Test
    void theEventFixtureMergesTheSameWay() {
        JsonNode events = Fixtures.json(Fixtures.EVENT_UPDATE);
        List<CacheEvent> batch = events.valueStream().flatMap(event -> event.path("data").valueStream())
            .map(data -> new CacheEvent(CacheEvent.Kind.UPDATE, data)).toList();

        CacheView after = cache.apply(batch);

        Light changed = after.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_2)).findFirst().orElseThrow();
        assertThat(changed.dimming().brightness()).isEqualTo(25.0);
        assertThat(changed.metadata().name()).isEqualTo("Light 2");
        assertThat(changed.colorTemperature().mirekSchema().mirekMinimum()).isEqualTo(153);
    }

    @Test
    void aNestedUpdateMergesKeyByKeyAndAnArrayReplaces() {
        CacheView after = cache.apply(List.of(
            update("{\"id\":\"%s\",\"type\":\"light\",\"color_temperature\":{\"mirek\":400}}"
                .formatted(FakeIds.LIGHT_2)),
            update("{\"id\":\"%s\",\"type\":\"light\",\"gradient\":{\"points\":[{\"color\":{\"xy\":{\"x\":0.1}}}]}}"
                .formatted(FakeIds.LIGHT_5))));

        Light temperature = after.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_2)).findFirst()
            .orElseThrow();
        Light gradient = after.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_5)).findFirst()
            .orElseThrow();
        assertThat(temperature.colorTemperature().mirek()).isEqualTo(400);
        assertThat(temperature.colorTemperature().mirekValid()).isTrue();
        assertThat(gradient.gradient().points()).hasSize(1);
        assertThat(gradient.gradient().mode()).isEqualTo("interpolated_palette");
    }

    @Test
    void anUpdateCanReplaceAScalarWithNull() {
        CacheView after = cache.apply(List.of(
            update("{\"id\":\"%s\",\"type\":\"light\",\"color_temperature\":{\"mirek\":null}}"
                .formatted(FakeIds.LIGHT_2))));

        assertThat(after.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_2)).findFirst().orElseThrow()
            .colorTemperature().mirek()).isNull();
    }

    @Test
    void anAddInsertsAndAReplacementAddOverwrites() {
        CacheView added = cache.apply(List.of(new CacheEvent(CacheEvent.Kind.ADD,
            json("{\"id\":\"new\",\"type\":\"light\",\"metadata\":{\"name\":\"Light 7\"}}"))));
        assertThat(added.lights()).hasSize(7);

        CacheView replaced = cache.apply(List.of(new CacheEvent(CacheEvent.Kind.ADD,
            json("{\"id\":\"new\",\"type\":\"light\",\"metadata\":{\"name\":\"Renamed\"}}"))));

        assertThat(replaced.lights()).hasSize(7);
        assertThat(replaced.lights().stream().filter(l -> l.id().equals("new")).findFirst().orElseThrow()
            .metadata().name()).isEqualTo("Renamed");
    }

    @Test
    void aDeleteRemoves() {
        CacheView after = cache.apply(List.of(new CacheEvent(CacheEvent.Kind.DELETE,
            json("{\"id\":\"%s\",\"type\":\"scene\"}".formatted(FakeIds.scene(5))))));

        assertThat(after.scenes()).hasSize(18);
        assertThat(after.scenes()).extracting(Scene::id).doesNotContain(FakeIds.scene(5));
    }

    @Test
    void anUpdateToAResourceTheCacheNeverSawIsIgnored() {
        CacheView after = cache.apply(List.of(update("{\"id\":\"ghost\",\"type\":\"light\",\"on\":{\"on\":true}}")));

        assertThat(after.lights()).hasSize(6);
    }

    @Test
    void eventsAboutOtherTypesOrWithoutAnIdAreIgnored() {
        CacheView after = cache.apply(List.of(
            update("{\"id\":\"x\",\"type\":\"geolocation\",\"is_configured\":true}"),
            update("{\"type\":\"light\",\"on\":{\"on\":true}}"),
            update("{\"id\":\"\",\"type\":\"light\"}"),
            update("{\"id\":\"%s\"}".formatted(FakeIds.LIGHT_1))));

        assertThat(after.lights()).hasSize(6);
        assertThat(after.lights().stream().filter(l -> l.id().equals(FakeIds.LIGHT_1)).findFirst().orElseThrow()
            .on().on()).isTrue();
    }

    @Test
    void aBatchOfEventsPublishesOneNewViewAndTheOldViewIsUntouched() {
        CacheView before = cache.current();

        CacheView after = cache.apply(List.of(
            update("{\"id\":\"%s\",\"type\":\"grouped_light\",\"on\":{\"on\":false}}"
                .formatted(FakeIds.GROUPED_ROOM_1)),
            update("{\"id\":\"%s\",\"type\":\"grouped_light\",\"dimming\":{\"brightness\":10.0}}"
                .formatted(FakeIds.GROUPED_ROOM_1))));

        assertThat(after).isNotSameAs(before);
        assertThat(cache.current()).isSameAs(after);
        assertThat(before.groupedLight(FakeIds.ROOM_1).orElseThrow().on().on()).isTrue();
        assertThat(before.groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness()).isEqualTo(60.0);
        assertThat(after.groupedLight(FakeIds.ROOM_1).orElseThrow().on().on()).isFalse();
        assertThat(after.groupedLight(FakeIds.ROOM_1).orElseThrow().dimming().brightness()).isEqualTo(10.0);
    }

    @Test
    void aBatchThatChangesNothingKeepsTheSameViewAndTheSameVersion() {
        CacheView before = cache.current();
        long version = cache.version();

        assertThat(cache.apply(List.of())).isSameAs(before);
        assertThat(cache.apply(List.of(
            update("{\"id\":\"ghost\",\"type\":\"light\",\"on\":{\"on\":true}}"),
            update("{\"id\":\"x\",\"type\":\"geolocation\"}"),
            new CacheEvent(CacheEvent.Kind.DELETE, json("{\"id\":\"ghost\",\"type\":\"light\"}")))))
            .isSameAs(before);

        assertThat(cache.version()).isEqualTo(version);
        assertThat(before.scenes()).hasSize(19);
    }

    @Test
    void aBatchWithOneRealChangeAmongIgnoredEventsPublishesAndBumpsTheVersion() {
        long version = cache.version();

        CacheView after = cache.apply(List.of(
            update("{\"id\":\"ghost\",\"type\":\"light\",\"on\":{\"on\":true}}"),
            update("{\"id\":\"%s\",\"type\":\"light\",\"on\":{\"on\":false}}".formatted(FakeIds.LIGHT_1))));

        assertThat(cache.version()).isEqualTo(version + 1);
        assertThat(after).isSameAs(cache.current());
    }

    @Test
    void aMembershipChangeIsPickedUpFromAnUpdatedRoom() {
        CacheView after = cache.apply(List.of(update("""
            {"id":"%s","type":"room","children":[{"rid":"%s","rtype":"device"}]}""".formatted(FakeIds.ROOM_1,
            FakeIds.DEVICE_6))));

        assertThat(after.lightsOf(FakeIds.ROOM_1)).containsExactly(FakeIds.LIGHT_6);
    }

    @Test
    void aResourceThatDoesNotFitItsRecordIsLeftOutAndTheRestSurvive() {
        CacheView after = cache.apply(List.of(
            new CacheEvent(CacheEvent.Kind.ADD, json("{\"id\":\"odd\",\"type\":\"light\",\"metadata\":\"nope\"}"))));

        assertThat(after.lights()).extracting(Light::id).doesNotContain("odd").hasSize(6);
    }

    @Test
    void aGroupedLightWithNoOwnerIsNotFoundByAnyOwner() {
        CacheView after = cache.apply(List.of(
            new CacheEvent(CacheEvent.Kind.ADD, json("{\"id\":\"orphan\",\"type\":\"grouped_light\"}"))));

        assertThat(after.groupedLight("orphan")).isEqualTo(Optional.empty());
    }

    @Test
    void aGroupWhoseChildIsAnUnknownDeviceOrAnotherTypeHasNoLightsFromIt() {
        CacheView after = cache.apply(List.of(update("""
            {"id":"%s","type":"zone","children":[{"rid":"missing","rtype":"device"},{"rid":"x","rtype":"scene"}]}"""
            .formatted(FakeIds.ZONE_A))));

        assertThat(after.lightsOf(FakeIds.ZONE_A)).isEmpty();
    }

    @Test
    void aDeviceServiceThatIsNotALightAddsNoLight() {
        CacheView after = cache.apply(List.of(update("""
            {"id":"%s","type":"device","services":[{"rid":"z","rtype":"zigbee_connectivity"}]}"""
            .formatted(FakeIds.DEVICE_1))));

        assertThat(after.lightsOf(FakeIds.ROOM_1)).doesNotContain(FakeIds.LIGHT_1);
    }
}
