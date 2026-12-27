package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import org.gregochr.home.admin.read.Checks;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class MusicKeysTest {

    private static String suggest(String name, String type) {
        return MusicKeys.suggest(name, type, new HashSet<>());
    }

    @ParameterizedTest
    @CsvSource(textBlock = """
        Dinner,                      dinner
        Late Night  Jazz!,           late_night_jazz
        Café Déjà Vu,                cafe_deja_vu
        __x__,                       x
        1989,                        album_1989
        !!!,                         album
        '',                          album
        \uD83C\uDFB5,                album
        ABC,                         abc
        """)
    void aKeyIsMadeFromTheName(String name, String key) {
        assertThat(suggest(name, "album")).isEqualTo(key);
        assertThat(Checks.key(suggest(name, "album"))).isTrue();
    }

    @Test
    void aTypeThatMakesNoKeyIsStillAnswered() {
        assertThat(suggest("", "!!")).isEqualTo("item");
        assertThat(suggest("", "")).isEqualTo("item");
    }

    @Test
    void aLongNameIsCutToAKeyOfThirtyTwoWithNoUnderscoreAtItsEnd() {
        assertThat(suggest("a".repeat(40), "album")).isEqualTo("a".repeat(32));
        assertThat(suggest("a".repeat(31) + " bcd", "album")).isEqualTo("a".repeat(31));
    }

    @Test
    void aTakenKeyGetsANumberAndALongOneIsCutToMakeRoom() {
        Set<String> taken = new HashSet<>(Set.of("dinner", "dinner_2"));

        assertThat(MusicKeys.suggest("Dinner", "album", taken)).isEqualTo("dinner_3");
        assertThat(MusicKeys.suggest("Dinner", "album", taken)).isEqualTo("dinner_4");
        assertThat(taken).contains("dinner_3", "dinner_4");

        Set<String> long32 = new HashSet<>(Set.of("a".repeat(32)));
        String second = MusicKeys.suggest("a".repeat(40), "album", long32);
        assertThat(second).isEqualTo("a".repeat(30) + "_2");
        assertThat(Checks.key(second)).isTrue();
    }

    @Test
    void theNumberedKeyOfACutNameHasNoDoubleUnderscore() {
        String name = "a".repeat(29) + " bcd";
        Set<String> taken = new HashSet<>(Set.of(MusicKeys.suggest(name, "album", new HashSet<>())));

        assertThat(MusicKeys.suggest(name, "album", taken)).isEqualTo("a".repeat(29) + "_2");
    }
}
