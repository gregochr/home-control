package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The host rules: every accepted and refused form, with the at-limit cases. */
class OutsideHostTest {

    private static String label(int length) {
        return "a".repeat(length);
    }

    @ParameterizedTest
    @ValueSource(strings = {"art.example.com", "a-b.co", "1.example.com", "a.b.c.d.example", "xlocalhost.com",
        "notlocal.example", "localhost.example.com", "internal.example.org", "mylocal.example.com",
        "xn--bcher-kva.example.com", "example.xn--p1ai", "EXAMPLE.Com"})
    void aPublicLookingNameIsAccepted(String name) {
        assertThat(OutsideHost.parse(name)).isPresent();
    }

    @Test
    void theNameIsKeptInLowerCase() {
        assertThat(OutsideHost.parse("ART.Example.COM").orElseThrow().name()).isEqualTo("art.example.com");
        assertThat(new OutsideHost("ART.Example.COM").name()).isEqualTo("art.example.com");
    }

    @Test
    void theLongestLabelAndTheLongestNameAreAcceptedAndOneOverIsRefused() {
        String sixtyThree = label(63) + ".com";
        String name253 = (label(63) + ".").repeat(3) + label(57) + ".com";
        assertThat(name253).hasSize(253);

        assertThat(OutsideHost.parse(sixtyThree)).isPresent();
        assertThat(OutsideHost.parse(label(64) + ".com")).isEmpty();
        assertThat(OutsideHost.parse(name253)).isPresent();
        assertThat(OutsideHost.parse("a" + name253)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"localhost", "foo.localhost", "x.local", "local", "x.home.arpa", "home.arpa",
        "x.internal", "internal", "x.ts.net", "ts.net", "deep.x.ts.net"})
    void aLocalOnlyNameIsRefused(String name) {
        assertThat(OutsideHost.parse(name)).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"example", "", ".", ".example.com", "example.com.", "a..com", "-a.example.com",
        "a-.example.com", "a_b.example.com", "exa mple.com", "a@b.example.com", "example.com:443", "[::1]",
        "127.0.0.1", "2130706433", "0x7f.0x1", "1." + "2.3.4", "example.123", "example.c0m", "example.xn--",
        "example.xn--a-", "bücher.example.com", "K.example.com", "ex\u0000ample.com", "example.com\n"})
    void aNumericOddOrUnsafeNameIsRefused(String name) {
        assertThat(OutsideHost.parse(name)).isEmpty();
        assertThatThrownBy(() -> new OutsideHost(name)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void nullIsRefusedBothWays() {
        assertThat(OutsideHost.parse(null)).isEmpty();
        assertThatThrownBy(() -> new OutsideHost(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void theHostIsNeverShown() {
        assertThat(new OutsideHost("art.example.com")).hasToString("OutsideHost[redacted]");
    }

    @Test
    void theFirstAndLastCapitalLettersAreLoweredAndTheCharactersAroundThemAreNot() {
        assertThat(OutsideHost.parse("A.EXAMPLE.COM").orElseThrow().name()).isEqualTo("a.example.com");
        assertThat(OutsideHost.parse("Z.Example.com").orElseThrow().name()).isEqualTo("z.example.com");
        assertThat(OutsideHost.parse("@.example.com")).isEmpty();
        assertThat(OutsideHost.parse("[.example.com")).isEmpty();
    }
}
