package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.testing.Ip;
import org.junit.jupiter.api.Test;

class LocalAddressTest {

    private final List<InetAddress> asked = new ArrayList<>();

    private LocalAddress.Route routeVia(InetAddress source) {
        return target -> {
            asked.add(target);
            return Optional.ofNullable(source);
        };
    }

    @Test
    void anAdvertiseIpIsUsedWhateverItsRange() {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LocalAddress.Choice choice = LocalAddress.choose(Optional.of(loopback), Optional.empty(),
            routeVia(Ip.doc(1)));
        assertThat(choice.accepted()).isTrue();
        assertThat(choice.address()).isEqualTo(loopback);
        assertThat(choice.reason()).isEqualTo("advertise-ip is set");
        assertThat(asked).isEmpty();
    }

    @Test
    void theRouteToAKnownSpeakerIsUsed() {
        LocalAddress.Choice choice = LocalAddress.choose(Optional.empty(), Optional.of(Ip.doc(9)),
            routeVia(Ip.doc(1)));
        assertThat(choice.address()).isEqualTo(Ip.doc(1));
        assertThat(choice.reason()).isEqualTo("the route to a known speaker");
        assertThat(asked).containsExactly(Ip.doc(9));
    }

    @Test
    void withNoKnownSpeakerTheRouteToTheSsdpGroupIsUsed() {
        LocalAddress.Choice choice = LocalAddress.choose(Optional.empty(), Optional.empty(), routeVia(Ip.doc(1)));
        assertThat(choice.address()).isEqualTo(Ip.doc(1));
        assertThat(choice.reason()).isEqualTo("the route to the SSDP group");
        assertThat(asked).containsExactly(Ip.v4(239, 255, 255, 250));
    }

    @Test
    void noRouteIsRefused() {
        LocalAddress.Choice choice = LocalAddress.choose(Optional.empty(), Optional.empty(), routeVia(null));
        assertThat(choice.accepted()).isFalse();
        assertThat(choice.address()).isNull();
        assertThat(choice.reason()).isEqualTo("there is no route to a speaker");
    }

    @Test
    void everyRangeASpeakerCannotReachIsRefused() {
        assertRefused(Ip.v6(1), "not IPv4");
        assertRefused(InetAddress.getLoopbackAddress(), "loopback");
        assertRefused(Ip.v4(0, 0, 0, 0), Ip.v4(0, 0, 0, 0).getHostAddress());
        assertRefused(Ip.v4(169, 254, 3, 4), "link-local");
        assertRefused(Ip.v4(172, 16, 0, 1), "Docker");
        assertRefused(Ip.v4(172, 31, 255, 1), "Docker");
        assertRefused(Ip.v4(100, 64, 0, 1), "Tailscale");
        assertRefused(Ip.v4(100, 127, 255, 1), "Tailscale");
    }

    @Test
    void theEdgesOfTheRefusedRangesAreAccepted() {
        assertAccepted(Ip.v4(172, 15, 0, 1));
        assertAccepted(Ip.v4(172, 32, 0, 1));
        assertAccepted(Ip.v4(100, 63, 0, 1));
        assertAccepted(Ip.v4(100, 128, 0, 1));
        assertAccepted(Ip.v4(171, 20, 0, 1));
        assertAccepted(Ip.v4(101, 70, 0, 1));
    }

    private void assertRefused(InetAddress source, String reasonPart) {
        LocalAddress.Choice choice = LocalAddress.choose(Optional.empty(), Optional.empty(), routeVia(source));
        assertThat(choice.accepted()).as(source.toString()).isFalse();
        assertThat(choice.reason()).contains(reasonPart);
    }

    private void assertAccepted(InetAddress source) {
        assertThat(LocalAddress.choose(Optional.empty(), Optional.empty(), routeVia(source)).address())
            .isEqualTo(source);
    }
}
