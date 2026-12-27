package org.gregochr.home.platform.core.text;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeviceTextTest {

    private static final int LONG = 1000;

    @Test
    void plainTextPassesThrough() {
        assertThat(DeviceText.sanitize("Radio 4 - Today", LONG)).isEqualTo("Radio 4 - Today");
    }

    @Test
    void nullBecomesEmpty() {
        assertThat(DeviceText.sanitize(null, LONG)).isEmpty();
    }

    @Test
    void stripsControlCharactersFromTheRangesAtTheirEdges() {
        assertThat(DeviceText.sanitize("a\u0000b\tc\nd\re\u001Ff\u007Fg\u0080h\u009Fi", LONG))
            .isEqualTo("abcdefghi");
    }

    @Test
    void keepsTheCharactersJustOutsideTheControlRanges() {
        assertThat(DeviceText.sanitize(" ~\u00A0\u00A1", LONG)).isEqualTo(" ~\u00A0\u00A1");
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u202A", "\u202B", "\u202C", "\u202D", "\u202E", "\u2066", "\u2067", "\u2068",
        "\u2069", "\u200E", "\u200F", "\u061C"})
    void stripsBidirectionalControls(String control) {
        assertThat(DeviceText.sanitize("ab" + control + "cd", LONG)).isEqualTo("abcd");
    }

    @Test
    void keepsTheCharactersJustOutsideTheBidiRanges() {
        assertThat(DeviceText.sanitize("\u2029\u202F\u2065\u206A\u200D\u0610", LONG))
            .isEqualTo("\u2029\u202F\u2065\u206A\u200D\u0610");
    }

    @Test
    void stripsCommandSubstitution() {
        assertThat(DeviceText.sanitize("Now $(playing) here", LONG)).isEqualTo("Now playing) here");
    }

    @Test
    void keepsLoneDollarsAndBrackets() {
        assertThat(DeviceText.sanitize("$5 (live) $", LONG)).isEqualTo("$5 (live) $");
    }

    @Test
    void stripsCommandSubstitutionThatStripsCreate() {
        assertThat(DeviceText.sanitize("$$((x", LONG)).isEqualTo("x");
        assertThat(DeviceText.sanitize("$$$(((x", LONG)).isEqualTo("x");
        assertThat(DeviceText.sanitize("$(\u0000$(", LONG)).isEmpty();
        assertThat(DeviceText.sanitize("$\u0000(", LONG)).isEmpty();
        assertThat(DeviceText.sanitize("$\u202E(", LONG)).isEmpty();
    }

    @Test
    void cutsToTheLimitInCodePoints() {
        assertThat(DeviceText.sanitize("abcdef", 3)).isEqualTo("abc");
        assertThat(DeviceText.sanitize("abcdef", 6)).isEqualTo("abcdef");
        assertThat(DeviceText.sanitize("abcdef", 7)).isEqualTo("abcdef");
        assertThat(DeviceText.sanitize("abcdef", 0)).isEmpty();
        assertThat(DeviceText.sanitize("abcdef", 5)).isEqualTo("abcde");
    }

    @Test
    void cutsAfterStrippingNotBefore() {
        assertThat(DeviceText.sanitize("a\u0000b\u0000c\u0000d", 3)).isEqualTo("abc");
    }

    @Test
    void neverSplitsASurrogatePair() {
        String note = "\uD83C\uDFB5";
        assertThat(DeviceText.sanitize("a" + note + "b", 2)).isEqualTo("a" + note);
        assertThat(DeviceText.sanitize("a" + note + "b", 1)).isEqualTo("a");
        assertThat(DeviceText.sanitize(note + note, 1)).isEqualTo(note);
        assertThat(DeviceText.sanitize(note + note, 2)).isEqualTo(note + note);
        assertThat(DeviceText.sanitize(note, 0)).isEmpty();
    }

    /** The first implementation, quadratic on hostile input, kept only to prove the single pass equals it. */
    private static String quadraticReference(String text, int maxLength) {
        StringBuilder kept = new StringBuilder(text.length());
        text.codePoints().filter(codePoint -> Character.getType(codePoint) != Character.CONTROL
            && !isBidi(codePoint)).forEach(kept::appendCodePoint);
        int at = kept.indexOf("$(");
        while (at >= 0) {
            kept.delete(at, at + 2);
            at = kept.indexOf("$(");
        }
        if (kept.codePointCount(0, kept.length()) > maxLength) {
            kept.setLength(kept.offsetByCodePoints(0, maxLength));
        }
        return kept.toString();
    }

    private static boolean isBidi(int codePoint) {
        return codePoint == 0x061C || codePoint == 0x200E || codePoint == 0x200F
            || codePoint >= 0x202A && codePoint <= 0x202E || codePoint >= 0x2066 && codePoint <= 0x2069;
    }

    // The two tests below split the proof: the differential test shows the single pass gives the same text as the old
    // quadratic implementation, and the timeout test shows it runs in linear time.
    // The next two tests split the proof: the differential test shows the single pass gives the same text as the old
    // quadratic implementation, and the timeout test shows it runs in linear time.
    @Test
    void theSinglePassEqualsTheQuadraticReferenceOnRandomInput() {
        String[] pieces = {"$", "(", "$(", ")", "a", "b", " ", "\u0000", "\n", "\u202e", "\u2066", "\u200e",
            "🎵", "é", "$$", "(("};
        Random random = new Random(20261208L);
        for (int round = 0; round < 20_000; round++) {
            StringBuilder text = new StringBuilder();
            int length = random.nextInt(40);
            for (int i = 0; i < length; i++) {
                text.append(pieces[random.nextInt(pieces.length)]);
            }
            int limit = random.nextInt(60);
            assertThat(DeviceText.sanitize(text.toString(), limit)).as("input %s limit %s", text, limit)
                .isEqualTo(quadraticReference(text.toString(), limit));
        }
    }

    @Test
    void aMegabyteOfNestedSubstitutionsIsCleanedInLinearTime() {
        int half = 512 * 1024;
        String nested = "$".repeat(half) + "(".repeat(half);
        String interleaved = "$(".repeat(half) + "x";

        // A linear-time assertion on CPU work, not a wait for another thread, so not TestPatience.
        assertTimeoutPreemptively(Duration.ofSeconds(5), () -> {
            assertThat(DeviceText.sanitize(nested, 100)).isEmpty();
            assertThat(DeviceText.sanitize(interleaved, 100)).isEqualTo("x");
            assertThat(DeviceText.sanitize("$".repeat(2 * half), 10)).isEqualTo("$".repeat(10));
        });
    }

    @Test
    void rejectsANegativeLimit() {
        assertThatIllegalArgumentException().isThrownBy(() -> DeviceText.sanitize("a", -1))
            .withMessage("maxLength must not be negative: -1");
        assertThat(DeviceText.sanitize("", 0)).isEmpty();
    }

    @Test
    void aSurrogateWithoutItsPairIsStrippedAndAPairIsKept() {
        assertThat(DeviceText.sanitize("a\ud83db\ude00c\ud83d\ude00$\ud83d(x", 20)).isEqualTo("abc\ud83d\ude00x");
    }
}
