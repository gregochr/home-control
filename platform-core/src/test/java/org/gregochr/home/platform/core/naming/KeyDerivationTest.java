package org.gregochr.home.platform.core.naming;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

class KeyDerivationTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "Living Room|living_room",
        "  Living   Room  |living_room",
        "Café Lumière|cafe_lumiere",
        "Kids' room #2|kids_room_2",
        "ROOM-1|room_1",
        "__x__|x",
        "a.b/c|a_b_c",
        "Ａｂｃ|abc"})
    void aNameBecomesLowerCaseWordsJoinedByUnderscores(String name, String key) {
        assertThat(KeyDerivation.derive(name)).contains(key);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "!!!", "日本語", "1room", "_1"})
    void aNameThatCannotMakeAValidKeyMakesNone(String name) {
        assertThat(KeyDerivation.derive(name)).isEmpty();
    }

    @Test
    void aKeyLongerThanThirtyTwoCharactersIsNotValidSoMakesNone() {
        assertThat(KeyDerivation.derive("a".repeat(33))).isEmpty();
        assertThat(KeyDerivation.derive("a".repeat(32))).isPresent();
    }

    @Test
    void theResultIsAlwaysAValidKey() {
        Optional<String> key = KeyDerivation.derive("Hallway (upstairs)");
        assertThat(key).contains("hallway_upstairs");
    }
}
