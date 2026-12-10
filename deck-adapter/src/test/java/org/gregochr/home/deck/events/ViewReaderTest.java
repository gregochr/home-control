package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Which path is which view, and that only the platform's {@code online} and {@code gone} are read. */
class ViewReaderTest {

    private static final String REPORTED = "{\"reported\":{\"online\":true,\"gone\":false},\"desired\":null}";

    private final ViewReader sonos = new ViewReader(ServiceName.SONOS);
    private final ViewReader hue = new ViewReader(ServiceName.HUE);

    private static tools.jackson.databind.JsonNode state() {
        return JsonMapper.builder().build().readTree(REPORTED);
    }

    @Test
    void aPathWithNoKindIsNotKept() {
        assertThat(sonos.read("/home", state())).isEmpty();
        assertThat(sonos.read("home", state())).isEmpty();
        assertThat(hue.read("/home", state())).isEmpty();
    }

    @Test
    void theStatusResourceIsTheOneKeyedHomeInTheServicesStatusKind() {
        assertThat(sonos.read("household/home", state()).orElseThrow().view()).isEqualTo(new SonosHomeView(true));
        assertThat(hue.read("bridge/home", state()).orElseThrow().view()).isEqualTo(new HueHomeView(true));
        assertThat(sonos.read("bridge/home", state())).isEmpty();
        assertThat(hue.read("household/home", state())).isEmpty();
    }
}
