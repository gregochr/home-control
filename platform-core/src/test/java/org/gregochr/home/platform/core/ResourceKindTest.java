package org.gregochr.home.platform.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ResourceKindTest {

    @ParameterizedTest
    @ValueSource(strings = {"rooms", "zones", "scenes", "bridge", "a", "thermostats_2"})
    void acceptsValidKinds(String value) {
        assertThat(ResourceKind.of(value).value()).isEqualTo(value);
        assertThat(ResourceKind.isValid(value)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "Rooms", "2rooms", "_rooms", "living rooms", "rooms/lounge",
        "abcdefghijklmnopqrstuvwxyz_012345"})
    void rejectsInvalidKinds(String value) {
        assertThatIllegalArgumentException()
            .isThrownBy(() -> ResourceKind.of(value))
            .withMessage("Invalid resource kind '" + value + "': use a lowercase letter, "
                + "then up to 31 lowercase letters, digits or underscores");
        assertThat(ResourceKind.isValid(value)).isFalse();
    }

    @Test
    void longestKindIsAsLongAsTheLongestKey() {
        String longest = "k" + "0".repeat(ResourceKey.MAX_LENGTH - 1);
        assertThat(ResourceKind.isValid(longest)).isTrue();
        assertThat(ResourceKind.isValid(longest + "0")).isFalse();
    }

    @Test
    void rejectsNull() {
        assertThatNullPointerException().isThrownBy(() -> ResourceKind.of(null)).withMessage("resource kind");
        assertThat(ResourceKind.isValid(null)).isFalse();
    }

    @Test
    void toStringIsTheBareValue() {
        assertThat(ResourceKind.of("rooms")).hasToString("rooms");
    }
}
