package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * The properties turn into settings, or refuse naming the key. Spring's binder drops an empty per-room cap before it
 * gets here, so a null cap cannot be made through a property or the YAML file; the refusal is the guard for any
 * other way of building the properties, and is checked here where it happens.
 */
class SonosPropertiesTest {

    @Test
    void aPerRoomCapWithNoValueIsRefusedNamingTheKey() {
        SonosProperties properties = new SonosProperties(8781, 3400, 1905, null, List.of(), null, 3, 60,
            Collections.singletonMap("kitchen", null), null, Duration.ofMinutes(10),
            new SonosProperties.Pins(Map.of(), Map.of()));

        assertThatThrownBy(properties::settings).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("sonos.max-volume-per-room.kitchen");
    }
}
