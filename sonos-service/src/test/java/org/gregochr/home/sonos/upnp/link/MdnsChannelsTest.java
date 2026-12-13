package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** Where a round listens: the interface of the address the link would advertise, chosen again for each round. */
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
    void anAdvertiseIpIsListenedOnWhateverItsRangeWithTheNetworkOfItsInterface() throws IOException {
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.of(LOOPBACK), target -> Optional.empty(),
            InterfaceLookup.host(), this::record);

        MdnsChannel channel = factory.open();

        assertThat(channel).isNotNull();
        assertThat(opened).hasSize(1);
        assertThat(opened.get(0).through()).isEqualTo(NetworkInterface.getByInetAddress(LOOPBACK));
        assertThat(opened.get(0).network().contains(LOOPBACK)).isTrue();
        assertThat(opened.get(0).network().contains(Ip.v4(127, 5, 5, 5))).isTrue();
        assertThat(opened.get(0).network().contains(Ip.doc(1))).isFalse();
    }

    @Test
    void theRouteToTheSpeakersChoosesTheAddressWhenThereIsNoAdvertiseIp() throws IOException {
        List<InetAddress> asked = new ArrayList<>();
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.empty(), target -> {
            asked.add(target);
            return Optional.of(Ip.doc(5));
        }, address -> NetworkInterface.getByInetAddress(LOOPBACK), this::record);

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class)
            .hasMessage("No interface has the local address");
        assertThat(asked).hasSize(1);
        assertThat(asked.get(0).isMulticastAddress()).isTrue();
        assertThat(opened).isEmpty();
    }

    @Test
    void anAddressNoInterfaceHasCannotBeListenedOn() {
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.of(Ip.doc(5)), target -> Optional.empty(),
            address -> null, this::record);

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class)
            .hasMessage("No interface has the local address");
        assertThat(opened).isEmpty();
    }

    @Test
    void anInterfaceWithNoPrefixForTheAddressCannotBeListenedOn() {
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.of(Ip.doc(5)), target -> Optional.empty(),
            address -> NetworkInterface.getByInetAddress(LOOPBACK), this::record);

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class)
            .hasMessage("No interface has the local address");
        assertThat(opened).isEmpty();
    }

    @Test
    void noRouteAtAllCannotBeListenedOnAndSaysWhy() {
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.empty(), target -> Optional.empty(),
            InterfaceLookup.host(), this::record);

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class)
            .hasMessage("There is no local address to listen on: there is no route to a speaker");
        assertThat(opened).isEmpty();
    }

    @Test
    void aRouteThroughAnAddressNoSpeakerCouldReachCannotBeListenedOn() {
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.empty(), target -> Optional.of(LOOPBACK),
            InterfaceLookup.host(), this::record);

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class)
            .hasMessage("There is no local address to listen on: the route's address is loopback");
    }

    @Test
    void theInterfaceIsLookedForAgainForEachRoundSoALateNetworkIsFoundOnALaterOne() throws IOException {
        List<Boolean> networkIsUp = new ArrayList<>(List.of(false, true));
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.of(LOOPBACK), target -> Optional.empty(),
            address -> networkIsUp.get(0) ? NetworkInterface.getByInetAddress(address) : null, this::record);

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class);
        networkIsUp.remove(0);

        assertThat(factory.open()).isNotNull();
        assertThat(opened).hasSize(1);
    }

    @Test
    void theProductionFactoryCannotOpenWithoutARoute() {
        MdnsChannelFactory factory = MdnsChannels.onTheLan(Optional.empty(), target -> Optional.empty());

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class);
    }
}
