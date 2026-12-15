package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Which addresses an outside art host may resolve to: every range at its edges, and what stands either side. */
class PublicAddressesTest {

    private static InetAddress ip(String literal) {
        return InetAddress.ofLiteral(literal.replace(',', '.').replace(';', ':'));
    }

    static Stream<Arguments> refusedV4Ranges() {
        return Stream.of(
            Arguments.of("0,0,0,0", "0,255,255,255"), Arguments.of("10,0,0,0", "10,255,255,255"),
            Arguments.of("100,64,0,0", "100,127,255,255"), Arguments.of("127,0,0,0", "127,255,255,255"),
            Arguments.of("169,254,0,0", "169,254,255,255"), Arguments.of("172,16,0,0", "172,31,255,255"),
            Arguments.of("192,168,0,0", "192,168,255,255"), Arguments.of("192,0,0,0", "192,0,0,255"),
            Arguments.of("192.0.2.0", "192.0.2.255"), Arguments.of("192,88,99,0", "192,88,99,255"),
            Arguments.of("198,18,0,0", "198,19,255,255"), Arguments.of("198.51.100.0", "198.51.100.255"),
            Arguments.of("203.0.113.0", "203.0.113.255"), Arguments.of("224,0,0,0", "239,255,255,255"),
            Arguments.of("240,0,0,0", "255,255,255,255"));
    }

    @ParameterizedTest
    @MethodSource("refusedV4Ranges")
    void everyRefusedIpv4RangeIsRefusedAtItsFirstAndLastAddress(String first, String last) {
        assertThat(PublicAddresses.isPublic(ip(first))).as(first).isFalse();
        assertThat(PublicAddresses.isPublic(ip(last))).as(last).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"10,1,2,3", "100,100,1,1", "172,20,9,9", "198,19,0,1", "233,252,0,1", "250,1,1,1"})
    void anAddressInsideARangeIsRefused(String inside) {
        assertThat(PublicAddresses.isPublic(ip(inside))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1,0,0,0", "8,8,8,8", "9,255,255,255", "11,0,0,0", "100,63,255,255", "100,128,0,0",
        "126,255,255,255", "128,0,0,0", "169,253,255,255", "169,255,0,0", "172,15,255,255", "172,32,0,0",
        "191,255,255,255", "192,0,1,0", "192,0,3,0", "192,88,98,255", "192,88,100,0", "192,167,255,255",
        "192,169,0,0", "198,17,255,255", "198,20,0,0", "198,51,99,255", "198,51,101,0", "203,0,112,255",
        "203,0,114,0", "223,255,255,255"})
    void theAddressesNextToARefusedRangeAreAllowed(String outside) {
        assertThat(PublicAddresses.isPublic(ip(outside))).as(outside).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2606;4700;;1111", "2a00;1450;4009;81f;;200e", "2000;;1", "2000;;",
        "3fff;ffff;ffff;ffff;ffff;ffff;ffff;ffff", "3fff;1000;;", "2001;200;;1", "2001;db7;ffff;;1", "2001;db9;;1",
        "2003;;1"})
    void aGlobalIpv6AddressOutsideTheRefusedRangesIsAllowed(String address) {
        assertThat(PublicAddresses.isPublic(ip(address))).as(address).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"1fff;ffff;ffff;ffff;ffff;ffff;ffff;ffff", "4000;;", ";;", "::1", "fe80;;1", "fec0;;1",
        "fc00;;1", "fd12;3456;;1", "ff02;;1", "100;;1", "64;ff9b;;808;808", "64;ff9b;1;;1", ";;808;808", "5f00;;1",
        "5f00;ffff;;1"})
    void anIpv6AddressOutsideTheGlobalRangeIsRefused(String address) {
        assertThat(PublicAddresses.isPublic(ip(address))).as(address).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"2001;;", "2001;1ff;ffff;ffff;ffff;ffff;ffff;ffff", "2001;0;4136;e378;8000;63bf;3fff;fdd2",
        "2001:db8::", "2001:db8:ffff:ffff:ffff:ffff:ffff:ffff", "2002;;", "2002;808;808;;1",
        "2002;ffff;ffff;ffff;ffff;ffff;ffff;ffff", "3fff;;", "3fff;fff;ffff;ffff;ffff;ffff;ffff;ffff"})
    void aRefusedGlobalRangeIsRefusedAtItsEdges(String address) {
        assertThat(PublicAddresses.isPublic(ip(address))).as(address).isFalse();
    }

    @Test
    void aMappedAnswerIsJudgedAsTheIpv4AddressItCarries() {
        InetAddress privateOne = ip(";;ffff;10,0,0,1");
        InetAddress publicOne = ip(";;ffff;8,8,8,8");

        assertThat(privateOne).isInstanceOf(Inet4Address.class);
        assertThat(PublicAddresses.isPublic(privateOne)).isFalse();
        assertThat(PublicAddresses.isPublic(publicOne)).isTrue();
    }
}
