package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.stream.Stream;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

/** The subnet art may be fetched from, and the host's-own-address check, with the interface lookup scripted. */
class AdvertisedSubnetTest {

    private static Inet4Address v4(String literal) {
        return (Inet4Address) InetAddress.ofLiteral(literal);
    }

    @ParameterizedTest
    @CsvSource({
        "192.0.2.0, 24, 192.0.2.0, true",
        "192.0.2.0, 24, 192.0.2.255, true",
        "192.0.2.9, 31, 192.0.2.8, true",
        "192.0.2.9, 31, 192.0.2.10, false",
        "192.0.2.9, 32, 192.0.2.9, true",
        "192.0.2.9, 32, 192.0.2.8, false",
        "192.0.2.9, 0, 203.0.113.1, true"})
    void aPrefixContainsExactlyTheAddressesOfItsNetwork(String network, int length, String candidate,
                                                        boolean contained) {
        assertThat(new AdvertisedSubnet.Prefix(v4(network), length).contains(InetAddress.ofLiteral(candidate)))
            .isEqualTo(contained);
    }

    @ParameterizedTest
    @MethodSource("edgesOfOtherNetworks")
    void aPrefixHoldsItsLastAddressAndNotTheNextOneOrThePreviousOne(InetAddress network, int length,
                                                                    InetAddress candidate, boolean contained) {
        assertThat(new AdvertisedSubnet.Prefix((Inet4Address) network, length).contains(candidate))
            .isEqualTo(contained);
    }

    static Stream<Arguments> edgesOfOtherNetworks() {
        return Stream.of(
            Arguments.of(Ip.v4(192, 0, 2, 0), 24, Ip.v4(192, 0, 3, 0), false),
            Arguments.of(Ip.v4(192, 0, 2, 0), 24, Ip.v4(192, 0, 1, 255), false),
            Arguments.of(Ip.v4(100, 64, 0, 1), 10, Ip.v4(100, 127, 255, 255), true),
            Arguments.of(Ip.v4(100, 64, 0, 1), 10, Ip.v4(100, 128, 0, 0), false));
    }

    @Test
    void anIpv6AddressIsNeverOnAnIpv4Network() {
        assertThat(new AdvertisedSubnet.Prefix(v4("192.0.2.1"), 0).contains(InetAddress.ofLiteral("2001:db8::1")))
            .isFalse();
    }

    @Test
    void aPrefixLengthOutsideZeroToThirtyTwoIsRefused() {
        assertThatThrownBy(() -> new AdvertisedSubnet.Prefix(v4("192.0.2.1"), -1))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdvertisedSubnet.Prefix(v4("192.0.2.1"), 33))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AdvertisedSubnet.Prefix(null, 24)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void anAddressNoInterfaceHasGivesNoPrefix() {
        assertThat(AdvertisedSubnet.prefixOf(v4("192.0.2.1"), address -> null)).isEmpty();
    }

    @Test
    void anAddressThatIsNotIpv4GivesNoPrefixAndTheHostIsNotAsked() {
        AtomicInteger asked = new AtomicInteger();

        assertThat(AdvertisedSubnet.prefixOf(InetAddress.ofLiteral("2001:db8::1"), address -> {
            asked.incrementAndGet();
            return null;
        })).isEmpty();
        assertThat(asked).hasValue(0);
    }

    @Test
    void anInterfaceThatCannotBeReadGivesNoPrefix() {
        assertThat(AdvertisedSubnet.prefixOf(v4("192.0.2.1"), address -> {
            throw new SocketException("scripted");
        })).isEmpty();
    }

    @Test
    void theLoopbackInterfaceGivesItsOwnPrefixThroughTheHostsRealLookup() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        if (!(loopback instanceof Inet4Address) || NetworkInterface.getByInetAddress(loopback) == null) {
            return;
        }

        Optional<AdvertisedSubnet.Prefix> prefix = AdvertisedSubnet.prefixOf(loopback, InterfaceLookup.host());

        assertThat(prefix).hasValueSatisfying(found -> assertThat(found.contains(loopback)).isTrue());
    }

    @Test
    void theSeamReadsTheAddressUntilItKnowsAPrefixThenKeepsIt() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        if (!(loopback instanceof Inet4Address) || NetworkInterface.getByInetAddress(loopback) == null) {
            return;
        }
        AtomicInteger reads = new AtomicInteger();
        AtomicReference<Optional<InetAddress>> advertise = new AtomicReference<>(Optional.empty());
        AdvertisedSubnet subnet = AdvertisedSubnet.ofInterfaces(() -> {
            reads.incrementAndGet();
            return advertise.get();
        }, InterfaceLookup.host());

        assertThat(subnet.prefix()).isEmpty();
        assertThat(reads).hasValue(1);
        advertise.set(Optional.of(loopback));
        assertThat(subnet.prefix()).isPresent();
        assertThat(reads).hasValue(2);
        assertThat(subnet.prefix()).isPresent();
        advertise.set(Optional.empty());
        assertThat(subnet.prefix()).isEmpty();
        advertise.set(Optional.of(loopback));
        assertThat(subnet.prefix()).isPresent();
    }

    @Test
    void thePrefixIsLookedUpOncePerAdvertiseAddressNotOncePerCall() throws Exception {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        AtomicInteger lookups = new AtomicInteger();
        AdvertisedSubnet subnet = AdvertisedSubnet.ofInterfaces(() -> Optional.of(loopback), address -> {
            lookups.incrementAndGet();
            return NetworkInterface.getByInetAddress(address);
        });

        subnet.prefix();
        subnet.prefix();
        subnet.prefix();

        assertThat(lookups.get()).isLessThanOrEqualTo(1);
    }

    @Test
    void theHostsOwnAddressCheckSaysTrueWhenAnInterfaceHasTheAddress() throws Exception {
        NetworkInterface any = NetworkInterface.networkInterfaces().findFirst().orElse(null);
        if (any == null) {
            return;
        }

        assertThat(OwnAddresses.of(address -> any).isOwn(InetAddress.getLoopbackAddress())).isTrue();
    }

    @Test
    void theHostsOwnAddressCheckSaysFalseWhenNoInterfaceHasTheAddress() {
        assertThat(OwnAddresses.of(address -> null).isOwn(v4("192.0.2.1"))).isFalse();
    }

    @Test
    void theHostsOwnAddressCheckFailsClosedWhenTheInterfacesCannotBeRead() {
        assertThat(OwnAddresses.of(address -> {
            throw new SocketException("scripted");
        }).isOwn(v4("192.0.2.1"))).isTrue();
    }
}
