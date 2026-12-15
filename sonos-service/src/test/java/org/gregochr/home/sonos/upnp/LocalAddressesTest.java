package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.net.SocketException;
import java.util.List;

import org.gregochr.home.sonos.upnp.LocalAddresses.Link;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** The host's own addresses and links, from a fake interface list: never a real interface. */
class LocalAddressesTest {

    private static InetAddress ip(String literal) {
        return InetAddress.ofLiteral(literal);
    }

    private static LocalAddresses with(Link... links) {
        return new LocalAddresses(() -> List.of(links));
    }

    @Test
    void anAddressOfAnInterfaceIsRefusedWhateverItsPrefix() {
        LocalAddresses local = with(new Link(ip("203.0.113.10"), 32), new Link(ip("2001:db8::5"), 128));

        assertThat(local.refuses(ip("203.0.113.10"))).isTrue();
        assertThat(local.refuses(ip("2001:db8::5"))).isTrue();
        assertThat(local.refuses(ip("203.0.113.11"))).isFalse();
        assertThat(local.refuses(ip("2001:db8:1::6"))).isFalse();
    }

    @Test
    void everyAddressOnAnIpv4LinkIsRefused() {
        LocalAddresses local = with(new Link(ip("198.51.100.10"), 24));

        assertThat(local.refuses(ip("198.51.100.0"))).isTrue();
        assertThat(local.refuses(ip("198.51.100.200"))).isTrue();
        assertThat(local.refuses(ip("198.51.100.255"))).isTrue();
        assertThat(local.refuses(Ip.v4(198, 51, 101, 1))).isFalse();
        assertThat(local.refuses(Ip.v4(198, 51, 99, 255))).isFalse();
    }

    @Test
    void everyAddressOnAnIpv6LinkIsRefused() {
        LocalAddresses local = with(new Link(ip("2001:db8:1:2::5"), 64));

        assertThat(local.refuses(ip("2001:db8:1:2::1"))).isTrue();
        assertThat(local.refuses(ip("2001:db8:1:2:ffff:ffff:ffff:ffff"))).isTrue();
        assertThat(local.refuses(ip("2001:db8:2:3::1"))).isFalse();
        assertThat(local.refuses(ip("198.51.100.1"))).isFalse();
    }

    @Test
    void aGlobalAddressOnA128IsRefusedAcrossItsWholeSlash48() {
        LocalAddresses local = with(new Link(ip("2001:db8:1:2::5"), 128));

        assertThat(local.refuses(ip("2001:db8:1:2::5"))).isTrue();
        assertThat(local.refuses(ip("2001:db8:1:2::99"))).isTrue();
        assertThat(local.refuses(ip("2001:db8:1:9::1"))).isTrue();
        assertThat(local.refuses(ip("2001:db8:1:ffff:ffff:ffff:ffff:ffff"))).isTrue();
        assertThat(local.refuses(ip("2001:db8:2:2::5"))).isFalse();
        assertThat(local.refuses(ip("2001:db8:0:2::5"))).isFalse();
    }

    @Test
    void aGlobalAddressWithAShorterPrefixThanAnEighthKeepsItsOwnPrefix() {
        LocalAddresses local = with(new Link(ip("2001:db8:1:2::5"), 32));

        assertThat(local.refuses(ip("2001:db8:ffff::1"))).isTrue();
        assertThat(local.refuses(Ip.v6Groups(0x2001, 0xdb9, 0, 0, 0, 0, 0, 1))).isFalse();
    }

    @Test
    void aLinkLocalOrUniqueLocalAddressIsNotWidenedToASlash48() {
        InetAddress linkLocal = Ip.v6Groups(0xfe80, 0, 0, 0, 1, 2, 3, 4);
        InetAddress unique = Ip.v6Groups(0xfd00, 1, 2, 3, 0, 0, 0, 5);
        LocalAddresses local = with(new Link(linkLocal, 128), new Link(unique, 128));

        assertThat(local.refuses(linkLocal)).isTrue();
        assertThat(local.refuses(Ip.v6Groups(0xfe80, 0, 0, 0, 0, 0, 0, 9))).isFalse();
        assertThat(local.refuses(unique)).isTrue();
        assertThat(local.refuses(Ip.v6Groups(0xfd00, 1, 2, 3, 0, 0, 0, 6))).isFalse();
    }

    @Test
    void loopbackUnspecifiedSiteLocalAndMulticastAddressesAreNotWidenedEither() {
        for (int first : new int[] {0xfec0, 0xff02}) {
            InetAddress own = Ip.v6Groups(first, 0, 0, 0, 0, 0, 0, 5);
            LocalAddresses local = with(new Link(own, 128));

            assertThat(local.refuses(own)).isTrue();
            assertThat(local.refuses(Ip.v6Groups(first, 0, 0, 0, 0, 0, 0, 7))).isFalse();
        }
        LocalAddresses unspecified = with(new Link(Ip.v6Groups(0, 0, 0, 0, 0, 0, 0, 0), 128));
        LocalAddresses loopback = with(new Link(Ip.v6Groups(0, 0, 0, 0, 0, 0, 0, 1), 128));

        assertThat(unspecified.refuses(Ip.v6Groups(0, 0, 0, 0, 0, 0, 0, 7))).isFalse();
        assertThat(loopback.refuses(Ip.v6Groups(0, 0, 0, 0, 0, 0, 0, 7))).isFalse();
    }

    @Test
    void anIpv4AddressIsNeverWidenedWhateverItsPrefix() {
        LocalAddresses local = with(new Link(ip("198.51.100.10"), 32));

        assertThat(local.refuses(ip("198.51.100.11"))).isFalse();
    }

    @Test
    void theLinksAreReadAfreshOnEveryQuestion() {
        List<Link> links = new java.util.concurrent.CopyOnWriteArrayList<>();
        LocalAddresses local = new LocalAddresses(() -> links);

        assertThat(local.refuses(ip("198.51.100.7"))).isFalse();
        links.add(new Link(ip("198.51.100.1"), 24));
        assertThat(local.refuses(ip("198.51.100.7"))).isTrue();
    }

    @Test
    void ifTheInterfacesCannotBeReadEverythingIsRefused() {
        LocalAddresses local = new LocalAddresses(() -> {
            throw new IllegalStateException("no interfaces");
        });

        assertThat(local.refuses(Ip.v4(8, 8, 8, 8))).isTrue();
    }

    @Test
    void theInterfaceReaderListsWhatTheSourceHasAndTheProductionCheckReadsNothingUntilAsked() {
        assertThat(LocalAddresses.read(java.util.stream.Stream::empty)).isEmpty();
        assertThat(LocalAddresses.ofInterfaces()).isNotNull();
    }

    @Test
    void anInterfaceListThatFailsToReadIsAnError() {
        assertThatThrownBy(() -> LocalAddresses.read(() -> {
            throw new SocketException("gone");
        })).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aLinkNeedsAnAddress() {
        assertThatThrownBy(() -> new Link(null, 24)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new LocalAddresses(null)).isInstanceOf(NullPointerException.class);
    }
}
