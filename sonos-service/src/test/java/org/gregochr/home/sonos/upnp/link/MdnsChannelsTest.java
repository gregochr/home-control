package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;

/** Where a round listens: the interface that has the link's accepted local address, looked for again each round. */
class MdnsChannelsTest {

    private static final InetAddress LOOPBACK = Ip.v4(127, 0, 0, 1);

    /** What the opener was asked to open. */
    private record Opened(NetworkInterface through, AdvertisedSubnet.Prefix network) {
    }

    private final ManualClock clock = new ManualClock();
    private final List<Opened> opened = new ArrayList<>();

    private MdnsChannel record(NetworkInterface through, AdvertisedSubnet.Prefix network) {
        opened.add(new Opened(through, network));
        return new FakeMdnsChannel(clock);
    }

    @Test
    void aLocalAddressIsListenedOnTheInterfaceItBelongsToWithThatInterfacesNetwork() throws IOException {
        MdnsChannelSource source = MdnsChannels.onTheLan(InterfaceLookup.host(), this::record);

        MdnsChannel channel = source.open(LOOPBACK);

        assertThat(channel).isNotNull();
        assertThat(opened).hasSize(1);
        assertThat(opened.get(0).through()).isEqualTo(NetworkInterface.getByInetAddress(LOOPBACK));
        assertThat(opened.get(0).network().contains(LOOPBACK)).isTrue();
        assertThat(opened.get(0).network().contains(Ip.v4(127, 5, 5, 5))).isTrue();
        assertThat(opened.get(0).network().contains(Ip.doc(1))).isFalse();
    }

    @Test
    void anAddressNoInterfaceHasCannotBeListenedOn() {
        MdnsChannelSource source = MdnsChannels.onTheLan(address -> null, this::record);

        assertThatThrownBy(() -> source.open(Ip.doc(5))).isInstanceOf(IOException.class)
            .hasMessage("No interface has the local address");
        assertThat(opened).isEmpty();
    }

    @Test
    void anInterfaceThatLacksTheAddressCannotBeListenedOn() {
        MdnsChannelSource source = MdnsChannels.onTheLan(address -> NetworkInterface.getByInetAddress(LOOPBACK),
            this::record);

        assertThatThrownBy(() -> source.open(Ip.doc(5))).isInstanceOf(IOException.class)
            .hasMessage("No interface has the local address");
        assertThat(opened).isEmpty();
    }

    @Test
    void anAddressThatIsNotIpv4CannotBeListenedOn() {
        MdnsChannelSource source = MdnsChannels.onTheLan(InterfaceLookup.host(), this::record);

        assertThatThrownBy(() -> source.open(InetAddress.ofLiteral("::1"))).isInstanceOf(IOException.class);
        assertThat(opened).isEmpty();
    }

    @Test
    void theInterfaceIsLookedForAgainForEachRoundSoALateNetworkIsFoundOnALaterOne() throws IOException {
        List<Boolean> networkIsUp = new ArrayList<>(List.of(false, true));
        MdnsChannelSource source = MdnsChannels.onTheLan(
            address -> networkIsUp.get(0) ? NetworkInterface.getByInetAddress(address) : null, this::record);

        assertThatThrownBy(() -> source.open(LOOPBACK)).isInstanceOf(IOException.class);
        networkIsUp.remove(0);

        assertThat(source.open(LOOPBACK)).isNotNull();
        assertThat(opened).hasSize(1);
    }

    @Test
    void aNetworkShorterThanSixteenBitsWarnsOnceForTheAddressAndStillOpens() throws IOException {
        try (LogCapture log = new LogCapture(MdnsChannels.class)) {
            MdnsChannelSource source = MdnsChannels.onTheLan(InterfaceLookup.host(), this::record);

            source.open(LOOPBACK);
            source.open(LOOPBACK);

            assertThat(log.messages()).containsExactly(
                "The network mDNS listens on has a prefix of /8, so its on-link check is almost vacuous");
            assertThat(opened).hasSize(2);
        }
    }

    @Test
    void theProductionSourceRefusesAnAddressNoInterfaceHas() {
        MdnsChannelSource source = MdnsChannels.onTheLan(new InetSocketAddress(Ip.v4(127, 0, 0, 2), 0));

        assertThatThrownBy(() -> source.open(Ip.doc(5))).isInstanceOf(IOException.class);
    }

    @Test
    void aNetworkOfSixteenBitsOrMoreDoesNotWarn() throws IOException {
        try (LogCapture log = new LogCapture(MdnsChannels.class)) {
            for (int length : new int[] {16, 24}) {
                MdnsChannels.onTheLan(address -> NetworkInterface.getByInetAddress(LOOPBACK),
                    (address, lookup) -> Optional.of(new AdvertisedSubnet.Prefix((Inet4Address) LOOPBACK, length)),
                    this::record).open(LOOPBACK);
            }

            assertThat(log.messages()).isEmpty();
            assertThat(opened).hasSize(2);
        }
    }

    @Test
    void aShortNetworkWarnsAgainForADifferentAddress() throws IOException {
        try (LogCapture log = new LogCapture(MdnsChannels.class)) {
            MdnsChannelSource source = MdnsChannels.onTheLan(address -> NetworkInterface.getByInetAddress(LOOPBACK),
                (address, lookup) -> Optional.of(new AdvertisedSubnet.Prefix((Inet4Address) LOOPBACK, 15)),
                this::record);

            source.open(LOOPBACK);
            source.open(Ip.v4(127, 0, 0, 2));

            assertThat(log.messages()).hasSize(2);
        }
    }

    @Test
    void theProductionSourceOpensItsChannelOnTheGroupItWasGivenAndJoinsItThere() throws IOException {
        // The group is a loopback address and the join is scripted, so nothing real is joined.
        List<InetAddress> joined = new ArrayList<>();
        MdnsChannelSource source = MdnsChannels.onTheLan(new InetSocketAddress(LOOPBACK, 0),
            (channel, group, through) -> {
                joined.add(group);
                return null;
            });

        try (MdnsChannel channel = source.open(LOOPBACK)) {
            assertThat(channel).isInstanceOf(MulticastMdnsChannel.class);
            assertThat(channel.network().contains(LOOPBACK)).isTrue();
        }
        assertThat(joined).containsExactly(LOOPBACK);
    }
}
