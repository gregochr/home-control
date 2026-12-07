package org.gregochr.home.platform.core.naming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class PinChecksTest {

    private static final String KIND = "svc.pins.rooms";
    private static final String ID_A = "0123456789abcdef";
    private static final String ID_B = "fedcba9876543210";

    @Test
    void validPinsAreKeptInOrder() {
        Map<String, String> pins = new LinkedHashMap<>();
        pins.put("lounge", ID_A);
        pins.put("hall", ID_B);

        assertThat(PinChecks.check(KIND, pins.entrySet()).entrySet())
            .containsExactly(Map.entry("lounge", ID_A), Map.entry("hall", ID_B));
    }

    @Test
    void noPinsIsFine() {
        assertThat(PinChecks.check(KIND, List.of())).isEmpty();
    }

    @Test
    void anUppercaseIdIsLowerCased() {
        assertThat(PinChecks.check(KIND, List.of(Map.entry("lounge", ID_A.toUpperCase()))))
            .containsEntry("lounge", ID_A);
    }

    @ParameterizedTest
    @ValueSource(strings = {"Lounge", "1lounge", "lounge room", "", "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"})
    void anInvalidKeyStopsStartupAndSaysWhichProperty(String key) {
        assertThatIllegalArgumentException().isThrownBy(() -> PinChecks.check(KIND, List.of(Map.entry(key, ID_A))))
            .withMessage(KIND + " has the key '" + key + "', which is not valid: use a lowercase letter, then up to "
                + "31 lowercase letters, digits or underscores");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "abc", "0123456789abcdeg", "0123456789abcdef0", "00000000-0000-4000-8000-000000000010"})
    void anInvalidIdStopsStartup(String id) {
        assertThatIllegalArgumentException().isThrownBy(() -> PinChecks.check(KIND, List.of(Map.entry("lounge", id))))
            .withMessage(KIND + ".lounge must be the 16 hex characters of an id from GET /v1/catalogue");
    }

    @Test
    void aNullIdStopsStartup() {
        Map<String, String> pins = new LinkedHashMap<>();
        pins.put("lounge", null);

        assertThatIllegalArgumentException().isThrownBy(() -> PinChecks.check(KIND, pins.entrySet()))
            .withMessageContaining(KIND + ".lounge");
    }

    @Test
    void theSameKeyTwiceStopsStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> PinChecks.check(KIND,
            List.of(Map.entry("movie", ID_A), Map.entry("movie", ID_B))))
            .withMessage(KIND + " pins the key 'movie' twice");
    }

    @Test
    void theSameIdUnderTwoKeysStopsStartup() {
        assertThatIllegalArgumentException().isThrownBy(() -> PinChecks.check(KIND,
            List.of(Map.entry("one", ID_A), Map.entry("two", ID_A))))
            .withMessage(KIND + ".two repeats an id that another pin of the same kind already uses");
    }
}
