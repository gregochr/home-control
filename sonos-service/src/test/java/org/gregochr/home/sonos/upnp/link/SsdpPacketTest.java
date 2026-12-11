package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** A packet's source is the plain IPv4 address whenever the sender was IPv4, however the socket reported it. */
class SsdpPacketTest {

    private static SsdpChannel.Packet packet(InetAddress source) {
        return new SsdpChannel.Packet(source, "text");
    }

    @Test
    void anIpv4MappedSourceBecomesTheIpv4AddressItCarries() {
        InetAddress mapped = Ip.mapped(Ip.doc(10));
        assertThat(mapped).as("the control: the test address really is IPv6").isInstanceOf(Inet6Address.class);
        assertThat(packet(mapped).source()).isInstanceOf(Inet4Address.class).isEqualTo(Ip.doc(10));
        assertThat(packet(mapped).source().getHostAddress()).isEqualTo(Ip.doc(10).getHostAddress());
    }

    @Test
    void anIpv4SourceIsKeptAsItIs() {
        InetAddress v4 = Ip.doc(10);
        assertThat(packet(v4).source()).isSameAs(v4);
    }

    @Test
    void aRealIpv6SourceIsKept() {
        InetAddress v6 = Ip.v6(5);
        assertThat(packet(v6).source()).isSameAs(v6);
    }

    @Test
    void aNullSourceIsKept() {
        assertThat(packet(null).source()).isNull();
    }

    @Test
    void anAddressThatIsNotMappedInAnyOneByteIsKept() {
        for (int position = 0; position < 12; position++) {
            byte[] bytes = new byte[16];
            bytes[10] = (byte) 0xFF;
            bytes[11] = (byte) 0xFF;
            bytes[15] = 5;
            // Bytes 0-9 must be zero, and 10 and 11 must be 0xFF: break each in turn.
            bytes[position] = position < 10 ? (byte) 1 : 0;
            InetAddress other = Ip.raw(bytes);
            assertThat(packet(other).source()).as("byte " + position).isSameAs(other);
        }
    }

    @Test
    void everyByteOfTheMappedAddressIsCarriedOver() {
        byte[] bytes = new byte[16];
        bytes[10] = (byte) 0xFF;
        bytes[11] = (byte) 0xFF;
        bytes[12] = (byte) 198;
        bytes[13] = 51;
        bytes[14] = 100;
        bytes[15] = 7;
        assertThat(packet(Ip.raw(bytes)).source()).isEqualTo(Ip.v4(198, 51, 100, 7));
    }

    @Test
    void anIpv4CompatibleAddressIsNotAnIpv4MappedOne() {
        byte[] bytes = new byte[16];
        bytes[15] = 5;
        InetAddress compatible = Ip.raw(bytes);
        assertThat(packet(compatible).source()).isSameAs(compatible);
    }
}
