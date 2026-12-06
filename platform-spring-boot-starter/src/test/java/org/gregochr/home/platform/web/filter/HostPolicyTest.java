package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The Host policy on its own: a trailing dot is the same name, on either side of the comparison. */
class HostPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"lounge.ts.net", "lounge.ts.net.", "LOUNGE.TS.NET.:8782", "lounge.ts.net:1"})
    void aConfiguredNameMatchesWithAndWithoutATrailingDot(String host) {
        assertThat(new HostPolicy(List.of("Lounge.ts.net.")).allows(host)).isTrue();
        assertThat(new HostPolicy(List.of("Lounge.ts.net")).allows(host)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"lounge.ts.net..", "other.ts.net.", ".", "", "a.lounge.ts.net."})
    void otherNamesAreStillRefused(String host) {
        assertThat(new HostPolicy(List.of("lounge.ts.net.")).allows(host)).isFalse();
    }

    @Test
    void localhostWithATrailingDotIsAllowedAndWithTwoIsNot() {
        HostPolicy policy = new HostPolicy(List.of());
        assertThat(policy.allows("localhost.")).isTrue();
        assertThat(policy.allows("localhost..")).isFalse();
    }
}
