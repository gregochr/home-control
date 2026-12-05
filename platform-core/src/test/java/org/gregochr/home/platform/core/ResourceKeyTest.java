package org.gregochr.home.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ResourceKeyTest {

    @ParameterizedTest
    @ValueSource(strings = {"a", "lounge", "kitchen_2", "z9", "abcdefghijklmnopqrstuvwxyz_01234"})
    void acceptsValidKeys(String value) {
        assertThat(ResourceKey.of(value).value()).isEqualTo(value);
        assertThat(ResourceKey.isValid(value)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Lounge", "2lounge", "_lounge", "living room", "living-room", "caf\u00E9",
        "abcdefghijklmnopqrstuvwxyz_012345"})
    void rejectsInvalidKeys(String value) {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> ResourceKey.of(value))
            .withMessage("Invalid resource key '" + value + "': use a lowercase letter, "
                + "then up to 31 lowercase letters, digits or underscores");
        assertThat(ResourceKey.isValid(value)).isFalse();
    }

    @Test
    void longestKeyIsExactlyMaxLength() {
        String longest = "k" + "0".repeat(ResourceKey.MAX_LENGTH - 1);
        assertThat(ResourceKey.isValid(longest)).isTrue();
        assertThat(ResourceKey.isValid(longest + "0")).isFalse();
    }

    @Test
    void rejectsNull() {
        assertThatNullPointerException().isThrownBy(() -> ResourceKey.of(null)).withMessage("resource key");
        assertThat(ResourceKey.isValid(null)).isFalse();
    }

    @Test
    void toStringIsTheBareValue() {
        assertThat(ResourceKey.of("lounge")).hasToString("lounge");
    }

    @Test
    void equalKeysAreEqual() {
        assertThat(ResourceKey.of("lounge")).isEqualTo(ResourceKey.of("lounge"))
            .isNotEqualTo(ResourceKey.of("kitchen"));
    }
}
