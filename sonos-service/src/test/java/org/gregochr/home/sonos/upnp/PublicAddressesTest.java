package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.stream.Stream;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Which addresses an outside art host may resolve to: every range at its edges, and what stands either side. */
class PublicAddressesTest {

    static Stream<Arguments> refusedV4Ranges() {
        return Stream.of(
            Arguments.of(Ip.v4(0, 0, 0, 0), Ip.v4(0, 255, 255, 255)),
            Arguments.of(Ip.v4(10, 0, 0, 0), Ip.v4(10, 255, 255, 255)),
            Arguments.of(Ip.v4(100, 64, 0, 0), Ip.v4(100, 127, 255, 255)),
            Arguments.of(Ip.v4(127, 0, 0, 0), Ip.v4(127, 255, 255, 255)),
            Arguments.of(Ip.v4(169, 254, 0, 0), Ip.v4(169, 254, 255, 255)),
            Arguments.of(Ip.v4(172, 16, 0, 0), Ip.v4(172, 31, 255, 255)),
            Arguments.of(Ip.v4(192, 168, 0, 0), Ip.v4(192, 168, 255, 255)),
            Arguments.of(Ip.v4(192, 0, 0, 0), Ip.v4(192, 0, 0, 255)),
            Arguments.of(InetAddress.ofLiteral("192.0.2.0"), InetAddress.ofLiteral("192.0.2.255")),
            Arguments.of(Ip.v4(192, 88, 99, 0), Ip.v4(192, 88, 99, 255)),
            Arguments.of(Ip.v4(198, 18, 0, 0), Ip.v4(198, 19, 255, 255)),
            Arguments.of(InetAddress.ofLiteral("198.51.100.0"), InetAddress.ofLiteral("198.51.100.255")),
            Arguments.of(InetAddress.ofLiteral("203.0.113.0"), InetAddress.ofLiteral("203.0.113.255")),
            Arguments.of(Ip.v4(224, 0, 0, 0), Ip.v4(239, 255, 255, 255)),
            Arguments.of(Ip.v4(240, 0, 0, 0), Ip.v4(255, 255, 255, 255)));
    }

    @ParameterizedTest
    @MethodSource("refusedV4Ranges")
    void everyRefusedIpv4RangeIsRefusedAtItsFirstAndLastAddress(InetAddress first, InetAddress last) {
        assertThat(PublicAddresses.isPublic(first)).as(first.getHostAddress()).isFalse();
        assertThat(PublicAddresses.isPublic(last)).as(last.getHostAddress()).isFalse();
    }

    static Stream<InetAddress> insideARange() {
        return Stream.of(
            Ip.v4(10, 1, 2, 3), Ip.v4(100, 100, 1, 1), Ip.v4(172, 20, 9, 9), Ip.v4(198, 19, 0, 1),
            Ip.v4(233, 252, 0, 1), Ip.v4(250, 1, 1, 1));
    }

    @ParameterizedTest
    @MethodSource("insideARange")
    void anAddressInsideARangeIsRefused(InetAddress inside) {
        assertThat(PublicAddresses.isPublic(inside)).isFalse();
    }

    static Stream<InetAddress> nextToARefusedRange() {
        return Stream.of(
            Ip.v4(1, 0, 0, 0), Ip.v4(8, 8, 8, 8), Ip.v4(9, 255, 255, 255), Ip.v4(11, 0, 0, 0),
            Ip.v4(100, 63, 255, 255), Ip.v4(100, 128, 0, 0), Ip.v4(126, 255, 255, 255), Ip.v4(128, 0, 0, 0),
            Ip.v4(169, 253, 255, 255), Ip.v4(169, 255, 0, 0), Ip.v4(172, 15, 255, 255), Ip.v4(172, 32, 0, 0),
            Ip.v4(191, 255, 255, 255), Ip.v4(192, 0, 1, 0), Ip.v4(192, 0, 3, 0), Ip.v4(192, 88, 98, 255),
            Ip.v4(192, 88, 100, 0), Ip.v4(192, 167, 255, 255), Ip.v4(192, 169, 0, 0), Ip.v4(198, 17, 255, 255),
            Ip.v4(198, 20, 0, 0), Ip.v4(198, 51, 99, 255), Ip.v4(198, 51, 101, 0), Ip.v4(203, 0, 112, 255),
            Ip.v4(203, 0, 114, 0), Ip.v4(223, 255, 255, 255));
    }

    @ParameterizedTest
    @MethodSource("nextToARefusedRange")
    void theAddressesNextToARefusedRangeAreAllowed(InetAddress outside) {
        assertThat(PublicAddresses.isPublic(outside)).as(outside.getHostAddress()).isTrue();
    }

    static Stream<InetAddress> globalAllowed() {
        return Stream.of(
            Ip.v6Groups(0x2606, 0x4700, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1111),
            Ip.v6Groups(0x2a00, 0x1450, 0x4009, 0x81f, 0x0, 0x0, 0x0, 0x200e),
            Ip.v6Groups(0x2000, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x2000, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0),
            Ip.v6Groups(0x3fff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff),
            Ip.v6Groups(0x3fff, 0x1000, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0),
            Ip.v6Groups(0x2001, 0x200, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x2001, 0xdb7, 0xffff, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x2001, 0xdb9, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x2003, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1));
    }

    @ParameterizedTest
    @MethodSource("globalAllowed")
    void aGlobalIpv6AddressOutsideTheRefusedRangesIsAllowed(InetAddress address) {
        assertThat(PublicAddresses.isPublic(address)).as(address.getHostAddress()).isTrue();
    }

    static Stream<InetAddress> outsideTheGlobalRange() {
        return Stream.of(
            Ip.v6Groups(0x1fff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff),
            Ip.v6Groups(0x4000, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0),
            Ip.v6Groups(0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0), InetAddress.ofLiteral("::1"),
            Ip.v6Groups(0xfe80, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0xfec0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0xfc00, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0xfd12, 0x3456, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0xff02, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x100, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x64, 0xff9b, 0x0, 0x0, 0x0, 0x0, 0x808, 0x808),
            Ip.v6Groups(0x64, 0xff9b, 0x1, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x808, 0x808),
            Ip.v6Groups(0x5f00, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x5f00, 0xffff, 0x0, 0x0, 0x0, 0x0, 0x0, 0x1));
    }

    @ParameterizedTest
    @MethodSource("outsideTheGlobalRange")
    void anIpv6AddressOutsideTheGlobalRangeIsRefused(InetAddress address) {
        assertThat(PublicAddresses.isPublic(address)).as(address.getHostAddress()).isFalse();
    }

    static Stream<InetAddress> refusedGlobalEdges() {
        return Stream.of(
            Ip.v6Groups(0x2001, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0),
            Ip.v6Groups(0x2001, 0x1ff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff),
            Ip.v6Groups(0x2001, 0x0, 0x4136, 0xe378, 0x8000, 0x63bf, 0x3fff, 0xfdd2),
            InetAddress.ofLiteral("2001:db8::"), InetAddress.ofLiteral("2001:db8:ffff:ffff:ffff:ffff:ffff:ffff"),
            Ip.v6Groups(0x2002, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0),
            Ip.v6Groups(0x2002, 0x808, 0x808, 0x0, 0x0, 0x0, 0x0, 0x1),
            Ip.v6Groups(0x2002, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff),
            Ip.v6Groups(0x3fff, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0, 0x0),
            Ip.v6Groups(0x3fff, 0xfff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff, 0xffff));
    }

    @ParameterizedTest
    @MethodSource("refusedGlobalEdges")
    void aRefusedGlobalRangeIsRefusedAtItsEdges(InetAddress address) {
        assertThat(PublicAddresses.isPublic(address)).as(address.getHostAddress()).isFalse();
    }

    @Test
    void aMappedAnswerIsJudgedAsTheIpv4AddressItCarries() {
        InetAddress privateOne = Ip.v6Groups(0, 0, 0, 0, 0, 0xffff, 0x0a00, 0x0001);
        InetAddress publicOne = Ip.v6Groups(0, 0, 0, 0, 0, 0xffff, 0x0808, 0x0808);

        assertThat(privateOne).isInstanceOf(Inet4Address.class);
        assertThat(PublicAddresses.isPublic(privateOne)).isFalse();
        assertThat(PublicAddresses.isPublic(publicOne)).isTrue();
    }
}
