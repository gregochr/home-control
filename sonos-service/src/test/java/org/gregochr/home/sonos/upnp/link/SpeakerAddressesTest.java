package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Optional;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

class SpeakerAddressesTest {

    private final SpeakerAddresses addresses = new SpeakerAddresses();

    @Test
    void anOrdinaryLanAddressIsAcceptable() {
        assertThat(addresses.isAcceptable(Ip.doc(10))).isTrue();
    }

    @Test
    void everyRangeAddressCheckRefusesIsRefused() {
        assertThat(addresses.isAcceptable(InetAddress.getLoopbackAddress())).isFalse();
        assertThat(addresses.isAcceptable(Ip.v4(0, 1, 2, 3))).isFalse();
        assertThat(addresses.isAcceptable(Ip.v4(169, 254, 1, 1))).isFalse();
        assertThat(addresses.isAcceptable(Ip.v4(224, 0, 0, 1))).isFalse();
        assertThat(addresses.isAcceptable(Ip.v4(239, 255, 255, 250))).isFalse();
        assertThat(addresses.isAcceptable(Ip.v4(255, 255, 255, 255))).isFalse();
        assertThat(addresses.isAcceptable(Ip.v6(1))).isFalse();
    }

    @Test
    void theServicesOwnAddressIsRefusedOnceItIsSet() {
        assertThat(addresses.isAcceptable(Ip.doc(5))).isTrue();
        addresses.own(Optional.of(Ip.doc(5)));
        assertThat(addresses.isAcceptable(Ip.doc(5))).isFalse();
        assertThat(addresses.isAcceptable(Ip.doc(6))).isTrue();
    }

    @Test
    void theOwnAddressIsReadBackAsItWasRecorded() {
        assertThat(addresses.ownAddress()).isEmpty();
        addresses.own(Optional.of(Ip.doc(5)));
        assertThat(addresses.ownAddress()).contains(Ip.doc(5));
    }

    @Test
    void clearingTheOwnAddressAcceptsItAgain() {
        addresses.own(Optional.of(Ip.doc(5)));
        addresses.own(Optional.empty());
        assertThat(addresses.isAcceptable(Ip.doc(5))).isTrue();
    }

    @Test
    void theProductionPolicyNeedsPort1400AndAnAcceptableAddress() {
        addresses.own(Optional.of(Ip.doc(5)));
        assertThat(addresses.policy().accepts(new InetSocketAddress(Ip.doc(10), 1400))).isTrue();
        assertThat(addresses.policy().accepts(new InetSocketAddress(Ip.doc(10), 1401))).isFalse();
        assertThat(addresses.policy().accepts(new InetSocketAddress(Ip.doc(5), 1400))).isFalse();
        assertThat(addresses.policy().accepts(new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400)))
            .isFalse();
    }
}
