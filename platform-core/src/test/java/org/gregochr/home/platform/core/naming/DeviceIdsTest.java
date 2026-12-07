package org.gregochr.home.platform.core.naming;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DeviceIdsTest {

    /*
     * Fixed vectors, worked out once with an independent SHA-256 over the prefix and the id. A service's ids are
     * shown to clients and named in pins, so a change here would silently break every pin: if these fail, the code
     * changed, not the vectors.
     */
    @Test
    void aHueIdKeepsTheValueItHadBeforeTheHashMovedHere() {
        assertThat(DeviceIds.of("hue:", "00000000-0000-4000-8000-000000000010")).isEqualTo("1c249c446cbcba6f");
    }

    @Test
    void aSecondPrefixHasItsOwnFixedVector() {
        assertThat(DeviceIds.of("sonos:", "RINCON_0000000000EXAMPLE01400")).isEqualTo("40fbca0a141d0eb9");
    }

    @Test
    void anEmptyRawIdHashesThePrefixAlone() {
        assertThat(DeviceIds.of("hue:", "")).isEqualTo("b627d4c6a1cf3bc4");
    }

    @Test
    void anIdIsSixteenHexCharactersAndStable() {
        String id = DeviceIds.of("hue:", "x");

        assertThat(id).hasSize(DeviceIds.LENGTH).matches("[0-9a-f]{16}");
        assertThat(DeviceIds.of("hue:", "x")).isEqualTo(id);
    }

    @Test
    void thePrefixAndTheRawIdBothChangeTheId() {
        String id = DeviceIds.of("hue:", "x");

        assertThat(DeviceIds.of("sonos:", "x")).isNotEqualTo(id);
        assertThat(DeviceIds.of("hue:", "y")).isNotEqualTo(id);
    }

    @Test
    void anUnavailableDigestIsAnIllegalState() {
        assertThatThrownBy(() -> DeviceIds.hash("NO-SUCH-DIGEST", "hue:", "x"))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("NO-SUCH-DIGEST");
    }

    @Test
    void validityNeedsExactlySixteenLowerCaseHexCharacters() {
        assertThat(DeviceIds.isValid("0123456789abcdef")).isTrue();
        assertThat(DeviceIds.isValid(null)).isFalse();
        assertThat(DeviceIds.isValid("0123456789ABCDEF")).isFalse();
        assertThat(DeviceIds.isValid("0123456789abcde")).isFalse();
        assertThat(DeviceIds.isValid("0123456789abcdef0")).isFalse();
        assertThat(DeviceIds.isValid("0123456789abcdeg")).isFalse();
    }
}
