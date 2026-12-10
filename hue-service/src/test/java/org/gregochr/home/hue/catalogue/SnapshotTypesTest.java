package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.hue.bridge.Color;
import org.gregochr.home.hue.bridge.ColorTemperature;
import org.gregochr.home.hue.bridge.Dimming;
import org.gregochr.home.hue.bridge.Effects;
import org.gregochr.home.hue.bridge.Gradient;
import org.gregochr.home.hue.bridge.Light;
import org.gregochr.home.hue.bridge.OnState;
import org.gregochr.home.hue.bridge.Xy;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** What a snapshot keeps of a light, which lights it keeps, and the store that holds one per group. */
class SnapshotTypesTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final Instant AT = Instant.parse("2026-12-07T20:00:00Z");

    private static LightSnapshot readable(Light light) {
        return LightSnapshot.of(light).orElseThrow();
    }

    private static Light light(String id, OnState on, Dimming dimming, ColorTemperature temperature, Color color,
            Gradient gradient, Effects effects) {
        return new Light(id, null, null, on, dimming, temperature, color, gradient, effects);
    }

    private static Light plain(String id) {
        return light(id, new OnState(true), new Dimming(50.0), null, null, null, null);
    }

    private static List<JsonNode> points() {
        return List.of(MAPPER.readTree("{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2}}}"));
    }

    @Test
    void aLightThatIsOnAndDimmableKeepsOnAndBrightness() {
        LightSnapshot kept = readable(plain("a"));
        assertThat(kept.on()).isTrue();
        assertThat(kept.brightness()).isEqualTo(50.0);
        assertThat(kept.dimmable()).isTrue();
        assertThat(kept.colour()).isNull();
        assertThat(kept.gradientPoints()).isNull();
        assertThat(kept.gradientMode()).isNull();
        assertThat(kept.effect()).isNull();
    }

    @Test
    void aLightThatIsOffIsKeptAsOff() {
        assertThat(readable(light("a", new OnState(false), null, null, null, null, null)).on()).isFalse();
    }

    @Test
    void aLightWithNoOnStateOrAnUnknownOneCannotBeReadAndIsNotCapturedAsOff() {
        assertThat(LightSnapshot.of(light("a", null, null, null, null, null, null))).isEmpty();
        assertThat(LightSnapshot.of(light("a", new OnState(null), null, null, null, null, null))).isEmpty();
    }

    @Test
    void aLightWithNoDimmingOrNoBrightnessCannotFade() {
        assertThat(readable(light("a", new OnState(true), null, null, null, null, null)).dimmable())
            .isFalse();
        assertThat(readable(light("a", new OnState(true), new Dimming(null), null, null, null, null))
            .dimmable()).isFalse();
    }

    @Test
    void aValidMirekIsKeptAsMirekEvenWhenAnXyColourIsAlsoReported() {
        Light both = light("a", new OnState(true), new Dimming(50.0), new ColorTemperature(300, true, null),
            new Color(new Xy(0.3, 0.3)), null, null);
        assertThat(readable(both).colour()).isEqualTo(new LightSnapshot.Mirek(300));
    }

    @Test
    void anInvalidMirekFallsBackToTheXyColour() {
        Light showingColour = light("a", new OnState(true), new Dimming(50.0),
            new ColorTemperature(null, false, null), new Color(new Xy(0.3, 0.32)), null, null);
        assertThat(readable(showingColour).colour()).isEqualTo(new LightSnapshot.Xy(0.3, 0.32));
    }

    @Test
    void aValidFlagWithNoMirekAlsoFallsBackToTheXyColour() {
        Light odd = light("a", new OnState(true), new Dimming(50.0), new ColorTemperature(null, true, null),
            new Color(new Xy(0.1, 0.2)), null, null);
        assertThat(readable(odd).colour()).isEqualTo(new LightSnapshot.Xy(0.1, 0.2));
    }

    @Test
    void aLightWithNeitherAValidMirekNorAnXyColourKeepsNoColour() {
        Light none = light("a", new OnState(true), new Dimming(50.0), new ColorTemperature(null, false, null),
            new Color(null), null, null);
        assertThat(readable(none).colour()).isNull();
        assertThat(readable(light("a", new OnState(true), new Dimming(50.0), null, new Color(null), null,
            null)).colour()).isNull();
    }

    @Test
    void aGradientKeepsItsPointsAndModeAndNothingElse() {
        Light gradient = light("a", new OnState(true), new Dimming(50.0), null, null, new Gradient(points(),
            "interpolated_palette"), null);
        LightSnapshot kept = readable(gradient);
        assertThat(kept.gradientPoints()).containsExactly(new LightSnapshot.Xy(0.1, 0.2));
        assertThat(kept.gradientMode()).isEqualTo("interpolated_palette");
    }

    @Test
    void aGradientPointKeepsItsXyAndNothingElseTheBridgeSentForIt() {
        List<JsonNode> read = List.of(
            MAPPER.readTree("{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2},\"gamut\":\"C\"},\"extra\":1}"),
            MAPPER.readTree("{\"color\":{}}"),
            MAPPER.readTree("{\"color\":{\"xy\":{\"x\":0.3}}}"),
            MAPPER.readTree("{\"color\":{\"xy\":{\"y\":0.3}}}"));
        LightSnapshot kept = readable(light("a", new OnState(true), new Dimming(50.0), null, null,
            new Gradient(read, "interpolated_palette"), null));
        assertThat(kept.gradientPoints()).containsExactly(new LightSnapshot.Xy(0.1, 0.2));
    }

    @Test
    void aGradientWhosePointsAllLackAnXyIsNotKept() {
        LightSnapshot kept = readable(light("a", new OnState(true), new Dimming(50.0), null, null,
            new Gradient(List.of(MAPPER.readTree("{}")), "interpolated_palette"), null));
        assertThat(kept.gradientPoints()).isNull();
        assertThat(kept.gradientMode()).isNull();
    }

    @Test
    void aGradientWithNoPointsIsNotKept() {
        assertThat(readable(light("a", new OnState(true), new Dimming(50.0), null, null,
            new Gradient(List.of(), "interpolated_palette"), null)).gradientPoints()).isNull();
        assertThat(readable(light("a", new OnState(true), new Dimming(50.0), null, null,
            new Gradient(null, "interpolated_palette"), null)).gradientMode()).isNull();
    }

    @Test
    void anEffectsStatusIsKeptAndAnEffectsObjectWithNoStatusCountsAsNoEffect() {
        assertThat(readable(light("a", new OnState(true), new Dimming(50.0), null, null, null,
            new Effects("candle", List.of("candle")))).effect()).isEqualTo("candle");
        assertThat(readable(light("a", new OnState(true), new Dimming(50.0), null, null, null,
            new Effects(null, List.of("candle")))).effect()).isEqualTo(LightSnapshot.NO_EFFECT);
    }

    @Test
    void theGradientPointsAreCopiedSoTheSnapshotCannotChangeUnderneath() {
        ArrayList<LightSnapshot.Xy> original = new ArrayList<>(List.of(new LightSnapshot.Xy(0.1, 0.2)));
        LightSnapshot kept = new LightSnapshot(true, 50.0, null, original, "x", null);
        original.clear();
        assertThat(kept.gradientPoints()).hasSize(1);
    }

    @Test
    void aSnapshotHoldsOnlyTheGroupsLightsThatTheReadIncluded() {
        Snapshot snapshot = Snapshot.capture(AT, Set.of("a", "b"), List.of(plain("a"), plain("b"), plain("c")))
            .snapshot();
        assertThat(snapshot.at()).isEqualTo(AT);
        assertThat(snapshot.lights()).containsOnlyKeys("a", "b");
        assertThat(snapshot.lights().get("a")).isEqualTo(readable(plain("a")));
    }

    @Test
    void aCaptureOfAWholeGroupIsCompleteAndHasNoUnreadableLights() {
        Snapshot.Capture capture = Snapshot.capture(AT, Set.of("a", "b"), List.of(plain("a"), plain("b")));

        assertThat(capture.complete()).isTrue();
        assertThat(capture.unreadable()).isEmpty();
        assertThat(capture.snapshot().lights()).containsOnlyKeys("a", "b");
    }

    @Test
    void aGroupLightThatTheReadLacksIsUnreadableAndTheCaptureIsIncomplete() {
        Snapshot.Capture capture = Snapshot.capture(AT, Set.of("a", "b", "c"), List.of(plain("a"), plain("c")));

        assertThat(capture.complete()).isFalse();
        assertThat(capture.unreadable()).containsExactly("b");
        assertThat(capture.snapshot().lights()).containsOnlyKeys("a", "c");
    }

    @Test
    void aGroupLightThatDoesNotSayWhetherItIsOnIsUnreadableNotOff() {
        Light unknown = light("b", new OnState(null), new Dimming(50.0), null, null, null, null);
        Light missing = light("c", null, new Dimming(50.0), null, null, null, null);

        Snapshot.Capture capture = Snapshot.capture(AT, Set.of("a", "b", "c"),
            List.of(plain("a"), unknown, missing));

        assertThat(capture.unreadable()).containsExactly("b", "c");
        assertThat(capture.snapshot().lights()).containsOnlyKeys("a");
    }

    @Test
    void theUnreadableIdsAreCopiedAndSorted() {
        List<String> source = new ArrayList<>(List.of("x"));
        Snapshot.Capture capture = new Snapshot.Capture(new Snapshot(AT, Map.of()), source);
        source.clear();
        assertThat(capture.unreadable()).containsExactly("x");
        assertThat(Snapshot.capture(AT, Set.of("z", "m", "a"), List.of()).unreadable())
            .containsExactly("a", "m", "z");
    }

    @Test
    void aSnapshotNeedsATimeAndCopiesItsLights() {
        assertThatNullPointerException().isThrownBy(() -> new Snapshot(null, Map.of()));
        HashMap<String, LightSnapshot> lights = new HashMap<>();
        lights.put("a", readable(plain("a")));
        Snapshot snapshot = new Snapshot(AT, lights);
        lights.clear();
        assertThat(snapshot.lights()).hasSize(1);
    }

    @Test
    void theStoreKeepsOneSnapshotPerGroupAndAReplacementWinsWholesale() {
        Snapshots store = new Snapshots();
        assertThat(store.get("g")).isEmpty();
        assertThat(store.at("g")).isNull();

        Snapshot first = Snapshot.capture(AT, Set.of("a"), List.of(plain("a"))).snapshot();
        Snapshot second = Snapshot.capture(AT.plusSeconds(60), Set.of("b"), List.of(plain("b"))).snapshot();
        store.put("g", first);
        store.put("other", second);
        assertThat(store.get("g")).contains(first);
        assertThat(store.at("g")).isEqualTo(AT);

        store.put("g", second);
        assertThat(store.get("g")).contains(second);
        assertThat(store.at("g")).isEqualTo(AT.plusSeconds(60));
        assertThat(store.get("g").orElseThrow().lights()).containsOnlyKeys("b");
    }

    @Test
    void aNewServiceHasNoSnapshotsSoARestartLosesThem() {
        CatalogueService service = new CatalogueService(Pins.NONE, new RecordingReports());
        service.cacheChanged(Fx.view());
        Catalogue.Group room = service.catalogue().orElseThrow().group(Fx.ROOM_1).orElseThrow();
        service.snapshotTaken(room, Snapshot.capture(AT, Set.of(Fx.id(100)), List.of(plain(Fx.id(100)))).snapshot());
        assertThat(service.snapshot(room)).isPresent();

        CatalogueService restarted = new CatalogueService(Pins.NONE, new RecordingReports());
        restarted.cacheChanged(Fx.view());
        assertThat(restarted.snapshot(restarted.catalogue().orElseThrow().group(Fx.ROOM_1).orElseThrow())).isEmpty();
    }

    @Test
    void takingASnapshotReportsTheGroupAgainWithItsTimeAndNoOtherGroup() {
        RecordingReports sink = new RecordingReports();
        CatalogueService service = new CatalogueService(Pins.NONE, sink);
        service.start();
        service.online(true);
        service.cacheChanged(Fx.view());
        Catalogue.Group room = service.catalogue().orElseThrow().group(Fx.ROOM_1).orElseThrow();

        service.snapshotTaken(room, Snapshot.capture(AT, Set.of(Fx.id(100)), List.of(plain(Fx.id(100)))).snapshot());

        assertThat(((GroupState) sink.lastReport(Fx.ROOM_1)).snapshotAt()).isEqualTo(AT);
        assertThat(((GroupState) sink.lastReport(Fx.ZONE_A)).snapshotAt()).isNull();
    }
}
