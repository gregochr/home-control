package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/** What the mDNS search tests share: one fake channel on a manual clock, and the packets of fake speakers. */
final class MdnsRig {

    static final SpeakerEndpointPolicy ANY_1400 = address -> address.getPort() == 1400;
    static final Duration INTERVAL = Duration.ofSeconds(1);
    static final Duration WINDOW = Duration.ofMillis(3500);
    static final int MDNS_PORT = 5353;

    final ManualClock clock = new ManualClock();
    final FakeMdnsChannel channel = new FakeMdnsChannel(clock);

    /** The fake player id of speaker number {@code number}, 1 to 99, in the shape the public-file scan allows. */
    static String player(int number) {
        return FakeIds.PLAYER_1.substring(0, 17) + String.format("%02d", number) + FakeIds.PLAYER_1.substring(19);
    }

    /** Where the fake speaker {@code number} lives (the documentation range). */
    static InetAddress host(int number) {
        return Ip.doc(number);
    }

    /** Where its packets come from: its address and the mDNS port. */
    static InetSocketAddress source(int number) {
        return new InetSocketAddress(host(number), MDNS_PORT);
    }

    /** The {@code location} a speaker at an address and port gives. */
    static String location(InetAddress host, int port) {
        return "http://" + host.getHostAddress() + ":" + port + "/xml/device_description.xml";
    }

    /** What fake speaker {@code number} sends. */
    static byte[] speaker(int number) {
        return MdnsPacketBuilder.speaker(player(number), FakeIds.HOUSEHOLD_1, location(host(number), 1400));
    }

    /** The claim fake speaker {@code number}'s packet makes. */
    static SsdpReplies.Found claim(int number) {
        return new SsdpReplies.Found(new PlayerId(player(number)), FakeIds.HOUSEHOLD_1,
            new InetSocketAddress(host(number), 1400));
    }

    /** Schedules fake speaker {@code number}'s packet at an offset in milliseconds. */
    MdnsRig speaks(int number, int offsetMillis) {
        channel.packet(Duration.ofMillis(offsetMillis), source(number), speaker(number));
        return this;
    }

    MdnsSearch search(int sends) {
        return new MdnsSearch(() -> channel, clock.ticker(), ANY_1400, sends, INTERVAL, WINDOW);
    }
}
