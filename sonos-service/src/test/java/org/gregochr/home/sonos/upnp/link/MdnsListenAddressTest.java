package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

/** Which local address an mDNS round listens on: the accepted one, else a fresh choice that is never recorded. */
class MdnsListenAddressTest {

    private static final InetAddress LAN = Ip.doc(20);
    private static final InetAddress OTHER = Ip.doc(21);

    private final ManualClock clock = new ManualClock();
    private final SpeakerAddresses addresses = new SpeakerAddresses();
    private final List<InetAddress> opened = new ArrayList<>();
    private final List<InetAddress> routed = new ArrayList<>();
    private Optional<InetAddress> routeGives = Optional.empty();

    private final FakeMdnsChannel channel = new FakeMdnsChannel(clock);
    private final MdnsChannelSource source = local -> {
        opened.add(local);
        return channel;
    };

    private LinkSettings settings(Optional<InetAddress> advertiseIp, List<InetSocketAddress> seeds) {
        return new LinkSettings("", advertiseIp, target -> {
            routed.add(target);
            return routeGives;
        }, new InetSocketAddress(LAN, 0), seeds, TestTimings.normal(), TestPatience.SOCKET, Optional.of(source));
    }

    private MdnsListenAddress factory(Optional<InetAddress> advertiseIp, List<InetSocketAddress> seeds) {
        return new MdnsListenAddress(source, addresses, settings(advertiseIp, seeds));
    }

    @Test
    void anAcceptedAddressIsUsedAndTheRouteIsNotAsked() throws IOException {
        addresses.own(Optional.of(LAN));
        routeGives = Optional.of(OTHER);

        assertThat(factory(Optional.empty(), List.of()).open()).isSameAs(channel);

        assertThat(opened).containsExactly(LAN);
        assertThat(routed).isEmpty();
    }

    @Test
    void withNoAcceptedAddressAndNoRouteTheRoundCannotOpenUntilTheNetworkComesUp() throws IOException {
        MdnsListenAddress factory = factory(Optional.empty(), List.of());

        assertThatThrownBy(factory::open).isInstanceOf(IOException.class)
            .hasMessageContaining("no route to a speaker");
        assertThat(opened).isEmpty();

        routeGives = Optional.of(LAN);
        assertThat(factory.open()).isSameAs(channel);

        assertThat(opened).containsExactly(LAN);
        assertThat(addresses.ownAddress()).as("eventing owns the accepted address").isEmpty();
    }

    @Test
    void afterAListenerBindFailureClearedTheAddressTheRoundOpensOnTheRoutesAddress() throws IOException {
        addresses.own(Optional.of(LAN));
        addresses.own(Optional.empty());
        routeGives = Optional.of(OTHER);

        assertThat(factory(Optional.empty(), List.of()).open()).isSameAs(channel);

        assertThat(opened).containsExactly(OTHER);
        assertThat(addresses.ownAddress()).isEmpty();
    }

    @Test
    void aRouteAddressThatIsRefusedOpensNothing() {
        routeGives = Optional.of(Ip.v4(127, 0, 0, 1));

        assertThatThrownBy(() -> factory(Optional.empty(), List.of()).open()).isInstanceOf(IOException.class)
            .hasMessageContaining("loopback");
        assertThat(opened).isEmpty();
    }

    @Test
    void theFirstSeedIsTheRouteTargetAndTheAdvertiseIpWinsWithoutAsking() throws IOException {
        routeGives = Optional.of(OTHER);
        assertThat(factory(Optional.empty(), List.of(new InetSocketAddress(Ip.doc(30), 1400))).open())
            .isSameAs(channel);

        assertThat(routed).containsExactly(Ip.doc(30));

        routed.clear();
        opened.clear();
        factory(Optional.of(LAN), List.of(new InetSocketAddress(Ip.doc(30), 1400))).open();

        assertThat(routed).isEmpty();
        assertThat(opened).containsExactly(LAN);
    }
}
