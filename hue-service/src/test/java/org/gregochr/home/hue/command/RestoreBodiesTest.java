package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.hue.catalogue.LightSnapshot;
import org.junit.jupiter.api.Test;

/** The body of each kind of light a restore puts back, built without a bridge. */
class RestoreBodiesTest {

    private static final List<LightSnapshot.Xy> POINTS = List.of(new LightSnapshot.Xy(0.1, 0.2));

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
    void aMirekIsWrittenAloneEvenWhenTheLightAlsoKeptAnXyColourAndAGradient() {
        assertThat(body(new LightSnapshot(true, 60.0, new LightSnapshot.Mirek(250), POINTS, "x", null), 1))
            .contains("\"color_temperature\":{\"mirek\":250}").doesNotContain("\"color\"")
            .doesNotContain("gradient");
    }

    @Test
    void aGradientIsWrittenAloneWhenThereIsNoMirekEvenIfTheLightKeptAnXyColour() {
        assertThat(body(new LightSnapshot(true, 60.0, new LightSnapshot.Xy(0.25, 0.5), POINTS, "interpolated_palette",
            null), 1))
            .contains("\"gradient\":{\"points\":[{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2}}}],"
                + "\"mode\":\"interpolated_palette\"}")
            .doesNotContain("\"color_temperature\"").doesNotContain("\"xy\":{\"x\":0.25");
        assertThat(body(new LightSnapshot(true, 60.0, null, POINTS, null, null), 1))
            .contains("\"gradient\":{\"points\":[{\"color\":{\"xy\":{\"x\":0.1,\"y\":0.2}}}]}")
            .doesNotContain("mode");
    }

    @Test
    void anXyColourIsWrittenWhenThereIsNeitherAMirekNorAGradient() {
        assertThat(body(new LightSnapshot(true, 60.0, new LightSnapshot.Xy(0.25, 0.5), null, null, null), 1))
            .contains("\"color\":{\"xy\":{\"x\":0.25,\"y\":0.5}}").doesNotContain("color_temperature")
            .doesNotContain("gradient");
    }

    @Test
    void anEffectIsWrittenAsTheEffectAndIsLeftOutForALightThatHasNone() {
        assertThat(body(new LightSnapshot(true, 60.0, null, null, null, "fireplace"), 1))
            .contains("\"effects\":{\"effect\":\"fireplace\"}");
        assertThat(body(new LightSnapshot(true, 60.0, null, null, null, null), 1)).doesNotContain("effect");
    }
}
