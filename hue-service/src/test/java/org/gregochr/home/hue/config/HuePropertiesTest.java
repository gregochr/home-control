package org.gregochr.home.hue.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/** The {@code hue} section's keys, their defaults, and the key that does not exist. */
class HuePropertiesTest {

    private static HueProperties bind(Map<String, String> properties) {
        return new Binder(new MapConfigurationPropertySource(properties)).bind("hue", HueProperties.class)
            .get();
    }

    @Test
    void theDefaultsAreThePortTheSecretsPathAndNoPins() {
        HueProperties properties = bind(Map.of("hue.bridge-ip", "192.0.2.1", "hue.bridge-id", "0000000000000000"));
        assertThat(properties.serverPort()).isEqualTo(8782);
        assertThat(properties.appKeyFile()).isEqualTo(Path.of("/run/secrets/hue.app-key"));
        assertThat(properties.tls().pinSha256()).isNull();
        assertThat(properties.pins().rooms()).isEmpty();
        assertThat(properties.pins().zones()).isEmpty();
        assertThat(properties.pins().scenes()).isEmpty();
        assertThat(properties.pins().lights()).isEmpty();
    }

    @Test
    void everyKeyIsBound() {
        HueProperties properties = bind(Map.of("hue.server-port", "9000", "hue.bridge-ip", "192.0.2.1",
            "hue.bridge-id", "0000000000000000", "hue.tls.pin-sha256", "ab".repeat(32), "hue.app-key-file",
            "/tmp/key", "hue.pins.rooms.lounge", "0123456789abcdef", "hue.pins.zones.up", "fedcba9876543210",
            "hue.pins.scenes.movie", "0000000000000001", "hue.pins.lights.lamp", "0000000000000002"));
        assertThat(properties.serverPort()).isEqualTo(9000);
        assertThat(properties.bridgeIp()).isEqualTo("192.0.2.1");
        assertThat(properties.bridgeId()).isEqualTo("0000000000000000");
        assertThat(properties.tls().pinSha256()).isEqualTo("ab".repeat(32));
        assertThat(properties.appKeyFile()).isEqualTo(Path.of("/tmp/key"));
        assertThat(properties.pins().rooms()).containsEntry("lounge", "0123456789abcdef");
        assertThat(properties.pins().zones()).containsEntry("up", "fedcba9876543210");
        assertThat(properties.pins().scenes()).containsEntry("movie", "0000000000000001");
        assertThat(properties.pins().lights()).containsEntry("lamp", "0000000000000002");
    }

    @Test
    void thereIsNoAppKeyProperty() {
        assertThat(HueProperties.class.getRecordComponents()).extracting(component -> component.getName())
            .noneMatch(name -> name.equalsIgnoreCase("appKey"));
    }

    @Test
    void theBrightnessStepDefaultsToFiveIsBoundAndMustBeFromOneToAHundred() {
        Map<String, String> base = Map.of("hue.bridge-ip", "192.0.2.1", "hue.bridge-id", "0000000000000000");
        assertThat(bind(base).brightnessStep()).isEqualTo(5);
        assertThat(bindStep("1").brightnessStep()).isEqualTo(1);
        assertThat(bindStep("100").brightnessStep()).isEqualTo(100);
        for (String bad : new String[] {"0", "101"}) {
            assertThatThrownBy(() -> bindStep(bad)).rootCause().isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("hue.brightness-step");
        }
    }

    private static HueProperties bindStep(String step) {
        return bind(Map.of("hue.bridge-ip", "192.0.2.1", "hue.bridge-id", "0000000000000000",
            "hue.brightness-step", step));
    }

    @Test
    void theRampLimitDefaultsToEightIsBoundAndMustBeAtLeastOne() {
        Map<String, String> base = Map.of("hue.bridge-ip", "192.0.2.1", "hue.bridge-id", "0000000000000000");
        assertThat(bind(base).ramps().maxActive()).isEqualTo(8);
        assertThat(bind(Map.of("hue.bridge-ip", "192.0.2.1", "hue.bridge-id", "0000000000000000",
            "hue.ramps.max-active", "3")).ramps().maxActive()).isEqualTo(3);
        assertThatThrownBy(() -> new HueProperties.Ramps(0)).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("max-active");
    }
}
