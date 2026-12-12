package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.admin.testing.Bodies;
import org.junit.jupiter.api.Test;

/** The status readers take each field of a status resource, and treat what is absent or odd as unknown. */
class StatusReaderTest {

    private static SonosStatus sonos(String body) {
        return ((Read.Got<SonosStatus>) StatusReader.sonos(Bodies.tree(body))).value();
    }

    private static HueStatus hue(String body) {
        return ((Read.Got<HueStatus>) StatusReader.hue(Bodies.tree(body))).value();
    }

    @Test
    void sonosHouseholdHomeIsReadInFull() {
        assertThat(sonos(Bodies.SONOS_STATE_WITH_STATUS)).isEqualTo(new SonosStatus(true, 3, "ssdp", false, true, 2));
    }

    @Test
    void hueBridgeHomeIsReadInFull() {
        assertThat(hue(Bodies.HUE_STATE_WITH_STATUS)).isEqualTo(new HueStatus(false, true, false, 0));
    }

    @Test
    void aStateWithoutTheStatusResourceIsUnknown() {
        assertThat(sonos("{\"resources\":{}}")).isSameAs(SonosStatus.UNKNOWN);
        assertThat(hue("{\"resources\":{}}")).isSameAs(HueStatus.UNKNOWN);
        assertThat(sonos("{\"resources\":{\"household/home\":[]}}")).isSameAs(SonosStatus.UNKNOWN);
        assertThat(hue("{\"resources\":{\"bridge/home\":\"x\"}}")).isSameAs(HueStatus.UNKNOWN);
    }

    @Test
    void aFieldOfAnotherTypeIsUnknown() {
        assertThat(sonos("{\"resources\":{\"household/home\":{\"reported\":{\"online\":\"yes\",\"playersFound\":\"3\","
            + "\"discovery\":5,\"apiDisabled\":1,\"eventsSilent\":[],\"unresolved\":\"none\"}}}}"))
            .isEqualTo(new SonosStatus(null, null, null, null, null, null));
        assertThat(hue("{\"resources\":{\"bridge/home\":{\"reported\":{\"online\":0,\"tlsFailed\":\"no\","
            + "\"keyRejected\":{},\"unresolved\":{}}}}}")).isEqualTo(new HueStatus(null, null, null, null));
    }

    @Test
    void aStatusResourceWithNoReportedPartIsUnknownFieldByField() {
        assertThat(sonos("{\"resources\":{\"household/home\":{}}}"))
            .isEqualTo(new SonosStatus(null, null, null, null, null, null));
        assertThat(hue("{\"resources\":{\"bridge/home\":{}}}")).isEqualTo(new HueStatus(null, null, null, null));
    }

    @Test
    void aBodyWithoutResourcesFailsTheRead() {
        assertThat(StatusReader.sonos(Bodies.tree("{}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
        assertThat(StatusReader.hue(Bodies.tree("{\"resources\":[]}"))).isEqualTo(new Read.Missing<>(Read.BAD_JSON));
    }

    @Test
    void aDiscoveryTextIsCleaned() {
        assertThat(sonos("{\"resources\":{\"household/home\":{\"reported\":{\"discovery\":\"s\\u0000sdp\"}}}}")
            .discovery()).doesNotContain("\u0000");
    }
}
