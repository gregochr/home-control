package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.naming.DeviceIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The two checks agree with the platform's own, which {@code read} may not use for the id (STEP-8). */
class ChecksTest {

    @ParameterizedTest
    @ValueSource(strings = {"0123456789abcdef", "ffffffffffffffff", "0000000000000000", "0123456789ABCDEF",
        "0123456789abcde", "0123456789abcdef0", "0123456789abcdeg", "", " 0123456789abcdef", "0123456789abcdef\n",
        "0123456789abcde٣"})
    @NullSource
    void anIdIsValidExactlyWhenThePlatformSaysSo(String id) {
        assertThat(Checks.id(id)).isEqualTo(DeviceIds.isValid(id));
    }

    /** Every text up to the given length over the given characters, the empty text included. */
    private static List<String> allTexts(List<String> alphabet, int maxLength) {
        List<String> all = new ArrayList<>(List.of(""));
        List<String> level = List.of("");
        for (int length = 1; length <= maxLength; length++) {
            List<String> next = new ArrayList<>();
            for (String prefix : level) {
                alphabet.forEach(character -> next.add(prefix + character));
            }
            all.addAll(next);
            level = next;
        }
        return all;
    }

    @Test
    void everyShortTextAndEveryLengthAroundTheLimitAgreesWithThePlatformForIds() {
        List<String> alphabet = List.of("0", "9", "a", "f", "g", "A", "_", "\n", " ", "٣");
        List<String> texts = new ArrayList<>(allTexts(alphabet, 3));
        for (int length = 0; length <= DeviceIds.LENGTH + 2; length++) {
            texts.add("a".repeat(length));
            texts.add("0".repeat(length));
            texts.add("a".repeat(Math.max(0, length - 1)) + "g");
            texts.add("a".repeat(Math.max(0, length - 1)) + "\n");
        }

        texts.forEach(text -> assertThat(Checks.id(text)).as("id [%s]", text).isEqualTo(DeviceIds.isValid(text)));
        assertThat(texts).anyMatch(Checks::id).anyMatch(text -> !Checks.id(text));
    }

    @Test
    void everyShortTextAndEveryLengthAroundTheLimitAgreesWithThePlatformForKeys() {
        List<String> alphabet = List.of("a", "z", "0", "_", "A", "-", " ", "/", "\n");
        List<String> texts = new ArrayList<>(allTexts(alphabet, 3));
        for (int length = 0; length <= ResourceKey.MAX_LENGTH + 2; length++) {
            texts.add("a".repeat(length));
            texts.add("a" + "0".repeat(Math.max(0, length - 1)));
            texts.add("a".repeat(Math.max(0, length - 1)) + "A");
        }

        texts.forEach(text -> assertThat(Checks.key(text)).as("key [%s]", text).isEqualTo(ResourceKey.isValid(text)));
        assertThat(texts).anyMatch(Checks::key).anyMatch(text -> !Checks.key(text));
    }

    @Test
    void theIdOfTheNamingRulesIsValid() {
        assertThat(Checks.id(DeviceIds.of("test", "raw"))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lounge", "bed_1", "a", "Lounge", "1room", "", "bad key", "bad-key", "a/b"})
    @NullSource
    void aKeyIsValidExactlyWhenThePlatformSaysSo(String key) {
        assertThat(Checks.key(key)).isEqualTo(ResourceKey.isValid(key));
    }
}
