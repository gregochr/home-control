package org.gregochr.home.hue.catalogue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PinRulesTest {

    private static final String ID_A = "0123456789abcdef";
    private static final String ID_B = "fedcba9876543210";

    @Test
    void validPinsAreKeptPerKind() {
        Pins pins = PinRules.parse(Map.of("lounge", ID_A), Map.of("upstairs", ID_B), Map.of("movie", ID_A),
            Map.of("lamp", ID_B));
        assertThat(pins.rooms()).containsEntry("lounge", ID_A);
        assertThat(pins.zones()).containsEntry("upstairs", ID_B);
        assertThat(pins.scenes()).containsEntry("movie", ID_A);
        assertThat(pins.lights()).containsEntry("lamp", ID_B);
    }

    @Test
    void noPinsAtAllIsFine() {
        assertThat(PinRules.parse(null, null, null, null)).isEqualTo(Pins.NONE);
    }

    @Test
    void anUppercaseIdIsLowerCased() {
        assertThat(PinRules.parse(Map.of("lounge", ID_A.toUpperCase()), null, null, null).rooms())
            .containsEntry("lounge", ID_A);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lounge", "1lounge", "lounge room", "", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void anInvalidKeyStopsStartupAndSaysWhichPin(String key) {
        Map<String, String> pins = Map.of(key, ID_A);
        assertThatIllegalArgumentException().isThrownBy(() -> PinRules.parse(pins, null, null, null))
            .withMessageContaining("hue.pins.rooms").withMessageContaining("not valid");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "0123456789abcdeg", "0123456789abcdef0", "00000000-0000-4000-8000-000000000010"})
    void anInvalidIdStopsStartup(String id) {
        Map<String, String> pins = Map.of("lounge", id);
        assertThatIllegalArgumentException().isThrownBy(() -> PinRules.parse(null, pins, null, null))
            .withMessageContaining("hue.pins.zones.lounge").withMessageContaining("16 hex");
    }

    @Test
    void aNullIdStopsStartup() {
        Map<String, String> pins = new LinkedHashMap<>();
        pins.put("lounge", null);
        assertThatIllegalArgumentException().isThrownBy(() -> PinRules.parse(null, null, null, pins))
            .withMessageContaining("hue.pins.lights.lounge");
    }

    @Test
    void theSameKeyTwiceStopsStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> PinRules.check("scenes", List.of(
            Map.entry("movie", ID_A), Map.entry("movie", ID_B)))).withMessageContaining("pins the key 'movie' twice");
    }

    @Test
    void theSameIdUnderTwoKeysStopsStartup() {
        Map<String, String> pins = new LinkedHashMap<>();
        pins.put("one", ID_A);
        pins.put("two", ID_A);
        assertThatIllegalArgumentException().isThrownBy(() -> PinRules.parse(pins, null, null, null))
            .withMessageContaining("hue.pins.rooms.two").withMessageContaining("repeats an id");
    }

    @Test
    void theSameIdInTwoKindsIsFine() {
        Pins pins = PinRules.parse(Map.of("one", ID_A), Map.of("one", ID_A), null, null);
        assertThat(pins.rooms()).isEqualTo(pins.zones());
    }
}
