package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The path rules: what may reach a request line, and the one place {@code %2F} is allowed. */
class OutsidePathTest {

    @ParameterizedTest
    @ValueSource(strings = {"/", "/a/b.png", "/a?", "/a?x=%2F", "/a?x=1&y=%2e%2E%5c", "/a/b?src=/../x",
        "/images/cover.png?src=a%2Fb&w=300", "/a-b_c~d!$&'()*+,=:@/x", "//x", "/a%41"})
    void aSafePathAndQueryAreAccepted(String value) {
        assertThat(OutsidePath.parse(value)).isPresent();
        assertThat(new OutsidePath(value).value()).isEqualTo(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "a/b", "?x=1", "/a b", "/a\\b", "/a#f", "/a\"b", "/a\r\nHost: x", "/a\nx", "/a\u0000",
        "/é", "/a;b", "/a?x=<", "/a%", "/a%2", "/a?x=%2", "/a?x=%zz", "/../a", "/a/./b", "/a/..", "/./",
        "/a/%2e%2e/b", "/a%2fb", "/a%2Fb", "/a%5cb", "/a%5Cb", "/a%2e", "/a%2E/b"})
    void anUnsafePathIsRefused(String value) {
        assertThat(OutsidePath.parse(value)).isEmpty();
        assertThatThrownBy(() -> new OutsidePath(value)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aPathAndQueryOfExactlyTheLimitAreAcceptedAndOneOverIsRefused() {
        String atLimit = "/" + "a".repeat(OutsidePath.MAX_LENGTH - 1);

        assertThat(atLimit).hasSize(2_048);
        assertThat(OutsidePath.parse(atLimit)).isPresent();
        assertThat(OutsidePath.parse(atLimit + "a")).isEmpty();
    }

    @Test
    void nullIsRefusedBothWays() {
        assertThat(OutsidePath.parse(null)).isEmpty();
        assertThatThrownBy(() -> new OutsidePath(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void thePathIsNeverShown() {
        assertThat(new OutsidePath("/a?token=secret")).hasToString("OutsidePath[redacted]");
    }
}
