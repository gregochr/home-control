package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** The range type under the address rules: prefixes on and off a byte boundary, both families, and its limits. */
class CidrTest {

    private static InetAddress ip(String literal) {
        return InetAddress.ofLiteral(literal);
    }

    @Test
    void aPrefixOnAByteBoundaryMatchesWholeBytes() {
        Cidr range = new Cidr(Ip.v4(10, 1, 0, 0), 16);

        assertThat(range.contains(Ip.v4(10, 1, 0, 0))).isTrue();
        assertThat(range.contains(Ip.v4(10, 1, 255, 255))).isTrue();
        assertThat(range.contains(Ip.v4(10, 2, 0, 0))).isFalse();
        assertThat(range.contains(Ip.v4(10, 0, 255, 255))).isFalse();
    }

    @Test
    void aPrefixInsideAByteMatchesItsBitsOnly() {
        Cidr range = new Cidr(Ip.v4(172, 16, 0, 0), 12);

        assertThat(range.contains(Ip.v4(172, 16, 0, 0))).isTrue();
        assertThat(range.contains(Ip.v4(172, 31, 255, 255))).isTrue();
        assertThat(range.contains(Ip.v4(172, 15, 255, 255))).isFalse();
        assertThat(range.contains(Ip.v4(172, 32, 0, 0))).isFalse();
    }

    @Test
    void bitsOfTheNetworkBeyondThePrefixAreIgnored() {
        assertThat(new Cidr(Ip.v4(10, 9, 9, 9), 8).contains(Ip.v4(10, 200, 1, 1))).isTrue();
    }

    @Test
    void aSingleAddressAndTheWholeSpaceAreRanges() {
        assertThat(Cidr.of("192.0.2.5/32").contains(ip("192.0.2.5"))).isTrue();
        assertThat(Cidr.of("192.0.2.5/32").contains(ip("192.0.2.6"))).isFalse();
        assertThat(new Cidr(Ip.v4(0, 0, 0, 0), 0).contains(ip("203.0.113.9"))).isTrue();
    }

    @Test
    void anIpv6RangeMatchesIpv6OnlyAndAnIpv4RangeIpv4Only() {
        assertThat(Cidr.of("2001:db8::/32").contains(ip("2001:db8:1::1"))).isTrue();
        assertThat(Cidr.of("2001:db8::/32").contains(Ip.v6Groups(0x2001, 0xdb9, 0, 0, 0, 0, 0, 1))).isFalse();
        assertThat(Cidr.of("2001:db8::/32").contains(ip("192.0.2.1"))).isFalse();
        assertThat(Cidr.of("192.0.2.0/24").contains(ip("2001:db8::1"))).isFalse();
    }

    @Test
    void aPrefixOutsideTheAddressSizeIsRefused() {
        InetAddress v4 = ip("192.0.2.0");

        assertThatThrownBy(() -> new Cidr(v4, 33)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Cidr(v4, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThat(new Cidr(v4, 32)).isNotNull();
    }
}
