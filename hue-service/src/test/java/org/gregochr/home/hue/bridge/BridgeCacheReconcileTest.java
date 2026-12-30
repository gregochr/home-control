package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.OptionalInt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** Merging a read of one resource type into the cache, and the version that guards it against a stale read. */
class BridgeCacheReconcileTest {

    private BridgeCache cache;

    @BeforeEach
    void readTheFixture() {
        cache = new BridgeCache(FakeIds.BRIDGE_ID);
        cache.replace(Fixtures.json(Fixtures.RESOURCES));
    }

    private static JsonNode groupedLights(String groupedId, double brightness) {
        return BridgeJson.mapper().readTree(MonitorRig.groupedLights(groupedId, brightness));
    }

    private double brightnessOf(String ownerId) {
        return cache.current().groupedLight(ownerId).orElseThrow().dimming().brightness();
    }

    @Test
    void aReadThatMatchesTheCacheChangesNothingAndPublishesNoNewView() {
        long version = cache.version();
        CacheView before = cache.current();

        OptionalInt differences = cache.reconcile("grouped_light", groupedLights(FakeIds.GROUPED_ROOM_1, 60.0),
            version);

        assertThat(differences).hasValue(0);
        assertThat(cache.current()).isSameAs(before);
        assertThat(cache.version()).isEqualTo(version);
    }

    @Test
    void aChangedResourceIsMergedAndCounted() {
        OptionalInt differences = cache.reconcile("grouped_light", groupedLights(FakeIds.GROUPED_ROOM_1, 10.0),
            cache.version());

        assertThat(differences).hasValue(1);
        assertThat(brightnessOf(FakeIds.ROOM_1)).isEqualTo(10.0);
    }

    @Test
    void aMergePublishesANewVersion() {
        long version = cache.version();

        cache.reconcile("grouped_light", groupedLights(FakeIds.GROUPED_ROOM_1, 10.0), version);

        assertThat(cache.version()).isEqualTo(version + 1);
    }

    @Test
    void aResourceTheReadLacksCountsAsRemovedAndANewOneAsAdded() {
        JsonNode read = BridgeJson.mapper().readTree("{\"errors\":[],\"data\":[{\"id\":\"" + FakeIds.scene(1)
            + "\",\"type\":\"scene\",\"metadata\":{\"name\":\"Only\"}}]}");

        OptionalInt differences = cache.reconcile("scene", read, cache.version());

        // Scene 1 changed, and the other 18 are gone.
        assertThat(differences).hasValue(19);
        assertThat(cache.current().scenes()).hasSize(1);
    }

    @Test
    void aNewResourceCountsAsAdded() {
        JsonNode read = BridgeJson.mapper().readTree("{\"errors\":[],\"data\":[{\"id\":\"" + FakeIds.scene(50)
            + "\",\"type\":\"scene\"}]}");

        OptionalInt differences = cache.reconcile("scene", read, cache.version());

        assertThat(differences).hasValue(20);
    }

    @Test
    void otherTypesAreLeftAlone() {
        int lights = cache.current().lights().size();
        int rooms = cache.current().rooms().size();

        cache.reconcile("grouped_light", groupedLights(FakeIds.GROUPED_ROOM_1, 10.0), cache.version());

        assertThat(cache.current().lights()).hasSize(lights);
        assertThat(cache.current().rooms()).hasSize(rooms);
    }

    @Test
    void aReadOverTakenByABatchIsNotMerged() {
        long version = cache.version();
        cache.apply(List.of(new CacheEvent(CacheEvent.Kind.UPDATE, BridgeJson.mapper().readTree(
            "{\"id\":\"" + FakeIds.LIGHT_1 + "\",\"type\":\"light\",\"dimming\":{\"brightness\":5.0}}"))));

        OptionalInt differences = cache.reconcile("grouped_light", groupedLights(FakeIds.GROUPED_ROOM_1, 10.0),
            version);

        assertThat(differences).isEmpty();
        assertThat(brightnessOf(FakeIds.ROOM_1)).isEqualTo(60.0);
    }

    @Test
    void aResponseWithoutADataArrayIsNotMergedSoAnErrorCannotWipeTheType() {
        OptionalInt differences = cache.reconcile("scene",
            BridgeJson.mapper().readTree("{\"errors\":[{\"description\":\"x\"}]}"), cache.version());

        assertThat(differences).isEmpty();
        assertThat(cache.current().scenes()).hasSize(19);
    }

    @Test
    void aTypeTheCacheDoesNotKeepIsNotMerged() {
        OptionalInt differences = cache.reconcile("geolocation",
            BridgeJson.mapper().readTree("{\"errors\":[],\"data\":[]}"), cache.version());

        assertThat(differences).isEmpty();
    }

    @Test
    void resourcesOfAnotherTypeOrWithoutAnIdInTheReadAreIgnored() {
        JsonNode read = BridgeJson.mapper().readTree("{\"errors\":[],\"data\":[{\"type\":\"light\",\"id\":\"x\"},"
            + "{\"type\":\"scene\"}]}");

        OptionalInt differences = cache.reconcile("scene", read, cache.version());

        assertThat(differences).hasValue(19);
        assertThat(cache.current().scenes()).isEmpty();
    }

    @Test
    void everyFullReadAndEveryBatchBumpsTheVersion() {
        BridgeCache own = new BridgeCache(FakeIds.BRIDGE_ID);
        assertThat(own.version()).isZero();

        own.replace(Fixtures.json(Fixtures.RESOURCES));
        assertThat(own.version()).isEqualTo(1);

        own.apply(List.of(new CacheEvent(CacheEvent.Kind.UPDATE, BridgeJson.mapper().readTree(
            "{\"id\":\"" + FakeIds.LIGHT_1 + "\",\"type\":\"light\",\"dimming\":{\"brightness\":5.0}}"))));
        assertThat(own.version()).isEqualTo(2);

        own.apply(List.of());
        assertThat(own.version()).as("a batch that changes nothing").isEqualTo(2);
    }

    @Test
    void whatAMergeWouldFindIsCountedWithoutMergingIt() {
        CacheView before = cache.current();

        assertThat(cache.differing("grouped_light", groupedLights(FakeIds.GROUPED_ROOM_1, 10.0), cache.version()))
            .hasValue(1);

        assertThat(cache.current()).isSameAs(before);
    }

    @Test
    void nothingIsCountedForAMergeThatWouldBeDropped() {
        JsonNode read = groupedLights(FakeIds.GROUPED_ROOM_1, 10.0);

        assertThat(cache.differing("grouped_light", read, cache.version() - 1)).isEmpty();
        assertThat(cache.differing("no_such_type", read, cache.version())).isEmpty();
        assertThat(cache.differing("grouped_light", BridgeJson.mapper().readTree("{}"), cache.version())).isEmpty();
    }
}
