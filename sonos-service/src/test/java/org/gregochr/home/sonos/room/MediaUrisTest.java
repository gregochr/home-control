package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Which media URIs name the same thing: a speaker's rewrite of {@code flags} and {@code sn} is not a difference. */
class MediaUrisTest {

    private static final String BROWSED = "x-sonosapi-stream:s12345?sid=279&flags=8292&sn=1";

    static Stream<Arguments> same() {
        return Stream.of(
            Arguments.of("flags differ", BROWSED, "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1"),
            Arguments.of("sn missing", BROWSED, "x-sonosapi-stream:s12345?sid=279&flags=8292"),
            Arguments.of("flags missing", BROWSED, "x-sonosapi-stream:s12345?sid=279&sn=1"),
            Arguments.of("order differs", "x-sonosapi-stream:s12345?sid=279&flags=40&sn=1",
                "x-sonosapi-stream:s12345?sn=1&sid=279&flags=40"),
            Arguments.of("radio scheme", "x-sonosapi-radio:ST%3a1?sid=236&flags=8296&sn=1",
                "x-sonosapi-radio:ST%3a1?flags=104&sid=236&sn=1"),
            Arguments.of("same string", "x-rincon-queue:RINCON_00000000000101400#0",
                "x-rincon-queue:RINCON_00000000000101400#0"),
            Arguments.of("no query on either side", "x-sonosapi-stream:s12345", "x-sonosapi-stream:s12345"),
            Arguments.of("only ignored parameters against none", "x-sonosapi-stream:s12345?flags=1&sn=1",
                "x-sonosapi-stream:s12345"),
            Arguments.of("a parameter without a value matches the empty value", "x-sonosapi-stream:s1?sid=1&x",
                "x-sonosapi-stream:s1?x=&sid=1&flags=2"),
            Arguments.of("a repeated parameter counts as often on both sides", "x-sonosapi-stream:s1?a=1&a=1&flags=2",
                "x-sonosapi-stream:s1?a=1&flags=3&a=1"));
    }

    static Stream<Arguments> different() {
        return Stream.of(
            Arguments.of("sid differs", BROWSED, "x-sonosapi-stream:s12345?sid=254&flags=8292&sn=1"),
            Arguments.of("station differs", BROWSED, "x-sonosapi-stream:s99999?sid=279&flags=8292&sn=1"),
            Arguments.of("an extra parameter", BROWSED, BROWSED + "&extra=1"),
            Arguments.of("a missing parameter", BROWSED + "&extra=1", BROWSED),
            Arguments.of("a repeated parameter counts", "x-sonosapi-stream:s1?a=1&a=1", "x-sonosapi-stream:s1?a=1"),
            Arguments.of("a value differs", "x-sonosapi-stream:s1?a=1", "x-sonosapi-stream:s1?a=2"),
            Arguments.of("a name that only starts with an ignored one", "x-sonosapi-stream:s1?flagsx=1",
                "x-sonosapi-stream:s1"),
            Arguments.of("a query against none", "x-sonosapi-stream:s1?sid=1", "x-sonosapi-stream:s1"),
            Arguments.of("http streams compare exactly", "http://h.example.com/live?flags=1",
                "http://h.example.com/live?flags=2"),
            Arguments.of("queues compare exactly", "x-rincon-queue:RINCON_00000000000101400#0",
                "x-rincon-queue:RINCON_00000000000101400#1"),
            Arguments.of("an mp3 radio compares exactly", "x-rincon-mp3radio://h.example.com/live?sn=1",
                "x-rincon-mp3radio://h.example.com/live"),
            Arguments.of("mixed schemes", "x-sonosapi-stream:s1?sid=1", "x-sonosapi-radio:s1?sid=1"),
            Arguments.of("one side has no scheme", "s1?sid=1&flags=1", "s1?sid=1&flags=2"),
            Arguments.of("the other side has no scheme", "x-sonosapi-stream:s1?flags=1", "s1?flags=2"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("same")
    void theseAreTheSameMedia(String why, String first, String second) {
        assertThat(MediaUris.same(first, second)).isTrue();
        assertThat(MediaUris.same(second, first)).isTrue();
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("different")
    void theseAreNot(String why, String first, String second) {
        assertThat(MediaUris.same(first, second)).isFalse();
        assertThat(MediaUris.same(second, first)).isFalse();
    }

    @Test
    void aMissingUriIsNeverTheSameAsAnything() {
        assertThat(MediaUris.same(null, null)).isFalse();
        assertThat(MediaUris.same(BROWSED, null)).isFalse();
        assertThat(MediaUris.same(null, BROWSED)).isFalse();
    }

    @Test
    void aBlankUriIsNeverTheSameAsAnythingNotEvenAnotherBlankOne() {
        assertThat(MediaUris.same("", "")).isFalse();
        assertThat(MediaUris.same(" ", " ")).isFalse();
        assertThat(MediaUris.same("", BROWSED)).isFalse();
        assertThat(MediaUris.same(BROWSED, " ")).isFalse();
    }

    @Test
    void theKeyOfAUriIgnoresWhatSameIgnoresAndKeepsTheRest() {
        assertThat(MediaUris.key(BROWSED)).isEqualTo(MediaUris.key("x-sonosapi-stream:s12345?sn=1&sid=279&flags=40"));
        assertThat(MediaUris.key("x-sonosapi-stream:s12345?sid=280&flags=8292"))
            .isNotEqualTo(MediaUris.key(BROWSED));
        assertThat(MediaUris.key("x-sonosapi-stream:s12345?flags=40"))
            .isEqualTo(MediaUris.key("x-sonosapi-stream:s12345?sn=1"));
        assertThat(MediaUris.key("x-rincon-queue:a?flags=1")).isNotEqualTo(MediaUris.key("x-rincon-queue:a?flags=2"));
    }

    @Test
    void theKeyIsAShortDigestThatHoldsNoPartOfTheUri() {
        String key = MediaUris.key(BROWSED);

        assertThat(key).hasSize(16).matches("[0-9a-f]{16}");
        assertThat(BROWSED).doesNotContain(key);
        assertThat(MediaUris.key("no-colon")).hasSize(16).isNotEqualTo(key);
    }

    @Test
    void aRuntimeWithoutTheDigestAlgorithmIsReportedNotHidden() {
        assertThatThrownBy(() -> MediaUris.digest("NO-SUCH-DIGEST", "x"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("NO-SUCH-DIGEST");
    }

    @Test
    void aMissingOrBlankUriHasNoKey() {
        assertThat(MediaUris.key(null)).isNull();
        assertThat(MediaUris.key(" ")).isNull();
    }

    @Test
    void theNormalFormIsEqualExactlyWhenTheMediaIsTheSame() {
        String listed = "x-sonosapi-stream:s1?sid=254&flags=8292&sn=1";
        String reported = "x-sonosapi-stream:s1?sn=1&flags=40&sid=254";

        assertThat(RelayUris.normal(listed)).isEqualTo(RelayUris.normal(reported));
        assertThat(RelayUris.normal("x-sonosapi-stream:s1?sid=255&flags=8292")).isNotEqualTo(RelayUris.normal(listed));
        assertThat(RelayUris.normal("x-rincon-queue:1#0")).isEqualTo("x-rincon-queue:1#0");
        assertThat(RelayUris.normal("")).isEmpty();
        assertThat(RelayUris.normal(" ")).isEqualTo(" ");
    }
}
