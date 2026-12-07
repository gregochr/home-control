package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.hue.catalogue.LightSnapshot;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The body of each kind of light a restore puts back, built without a bridge. */
class RestoreBodiesTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final List<JsonNode> POINTS = List.of(MAPPER.readTree("{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2}}}"));

    private static String body(LightSnapshot light, int durationMs) {
        return RestoreBodies.of(light, durationMs).toString();
    }

    @Test
    void aLightWithNoDimmingGetsOnAndNoDurationWhetherItWasOnOrOff() {
        assertThat(body(new LightSnapshot(true, null, null, null, null, null), 500))
            .isEqualTo("{\"on\":{\"on\":true}}");
        assertThat(body(new LightSnapshot(false, null, null, null, null, null), 500))
            .isEqualTo("{\"on\":{\"on\":false}}");
    }

    @Test
    void aDimmableLightThatWasOffGetsOffAndTheDurationOnly() {
        LightSnapshot wasOff = new LightSnapshot(false, 60.0, new LightSnapshot.Mirek(300), POINTS, "x", "candle");
        assertThat(body(wasOff, 500)).isEqualTo("{\"on\":{\"on\":false},\"dynamics\":{\"duration\":500}}");
    }

    @Test
    void aDimmableLightThatWasOnWithNothingElseGetsOnBrightnessAndTheDuration() {
        assertThat(body(new LightSnapshot(true, 60.0, null, null, null, null), 0))
            .isEqualTo("{\"on\":{\"on\":true},\"dimming\":{\"brightness\":60.0},\"dynamics\":{\"duration\":0}}");
    }

    @Test
    void aMirekAnXyColourAndAGradientWithAndWithoutAModeAreEachWrittenAsKept() {
        assertThat(body(new LightSnapshot(true, 60.0, new LightSnapshot.Mirek(250), null, null, null), 1))
            .contains("\"color_temperature\":{\"mirek\":250}").doesNotContain("\"color\"");
        assertThat(body(new LightSnapshot(true, 60.0, new LightSnapshot.Xy(0.25, 0.5), null, null, null), 1))
            .contains("\"color\":{\"xy\":{\"x\":0.25,\"y\":0.5}}").doesNotContain("color_temperature");
        assertThat(body(new LightSnapshot(true, 60.0, null, POINTS, "interpolated_palette", null), 1))
            .contains("\"gradient\":{\"points\":[{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2}}}],"
                + "\"mode\":\"interpolated_palette\"}");
        assertThat(body(new LightSnapshot(true, 60.0, null, POINTS, null, null), 1))
            .contains("\"gradient\":{\"points\":[{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2}}}]}");
    }

    @Test
    void anEffectIsWrittenAsTheEffectAndIsLeftOutForALightThatHasNone() {
        assertThat(body(new LightSnapshot(true, 60.0, null, null, null, "fireplace"), 1))
            .contains("\"effects\":{\"effect\":\"fireplace\"}");
        assertThat(body(new LightSnapshot(true, 60.0, null, null, null, null), 1)).doesNotContain("effect");
    }

    @Test
    void theGradientPointsInTheBodyAreCopiesOfTheSnapshotsOwn() {
        JsonNode first = RestoreBodies.of(new LightSnapshot(true, 60.0, null, POINTS, null, null), 1);
        ((ObjectNode) first.path("gradient").path("points").get(0)).put("changed", true);
        assertThat(POINTS.get(0).has("changed")).isFalse();
    }
}
