package org.gregochr.home.admin.read;

import static org.assertj.core.api.Assertions.assertThat;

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
