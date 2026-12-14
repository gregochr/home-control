package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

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
            new SonosProperties.Pins(Map.of(), Map.of()), true, "224.0.0.251",
            new SonosProperties.Art("any", List.of()));

        assertThatThrownBy(properties::settings).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("sonos.max-volume-per-room.kitchen");
    }

    private static boolean mdnsBoundFrom(Map<String, String> source) {
        Map<String, String> withGroup = new HashMap<>(source);
        withGroup.put("sonos.mdns-group", "224.0.0.251");
        return new Binder(new MapConfigurationPropertySource(withGroup)).bind("sonos", SonosProperties.class)
            .get().settings().mdns();
    }

    @Test
    void mdnsIsOnWhenTheKeyIsAbsent() {
        assertThat(mdnsBoundFrom(Map.of("sonos.max-volume", "60"))).isTrue();
    }

    @Test
    void mdnsFollowsTheKeyWhenItIsSet() {
        assertThat(mdnsBoundFrom(Map.of("sonos.mdns", "true"))).isTrue();
        assertThat(mdnsBoundFrom(Map.of("sonos.mdns", "false"))).isFalse();
    }
}
