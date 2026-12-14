package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/**
 * {@code sonos.mdns-group}: read and checked only while mDNS is on, and then it must be link-local multicast. The
 * fixture scan allows only the mDNS and SSDP groups among multicast literals, so a custom link-local group
 * (neither of those) cannot be written here and its acceptance goes untested.
 */
class SonosSettingsMdnsGroupTest {

    private static SonosSettings.Raw raw(boolean mdns, String group) {
        return new SonosSettings.Raw(8781, 3400, 1905, "", List.of(), "", 3, 60, Map.of(), "",
            Duration.ofMinutes(10), Map.of(), Map.of(), mdns, group, new SonosSettings.Raw.Art("any", List.of()));
    }

    @Test
    void theStandardGroupIsAccepted() {
        assertThat(SonosSettings.parse(raw(true, "224.0.0.251")).mdnsGroup())
            .isEqualTo(InetAddress.ofLiteral("224.0.0.251"));
    }

    @Test
    void theGroupIsTrimmedAndUsedAsGiven() {
        assertThat(SonosSettings.parse(raw(true, " 224.0.0.251 ")).mdnsGroup())
            .isEqualTo(InetAddress.ofLiteral("224.0.0.251"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "  ", "mdns.local", "localhost", "2001:db8::fb", "224.0.0", "224.0.0.251.1"})
    // "localhost" resolves to a non-multicast address: a lookup would give the multicast message, not this one.
    void whatIsNotAnIpv4LiteralIsRefusedNamingTheSetting(String text) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(true, text))).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("sonos.mdns-group must be an IPv4 literal");
    }

    @Test
    void noValueAtAllIsRefusedLikeAnyOtherBadOne() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(true, null))).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("sonos.mdns-group must be an IPv4 literal");
    }

    @ParameterizedTest
    @ValueSource(strings = {"192.0.2.5", "127.0.0.1", "198.51.100.7", "203.0.113.9"})
    void anAddressThatIsNotMulticastIsRefused(String text) {
        assertThatThrownBy(() -> SonosSettings.parse(raw(true, text))).isInstanceOf(IllegalArgumentException.class)
            .hasMessage("sonos.mdns-group must be a multicast address");
    }

    @Test
    void aMulticastAddressThatIsNotLinkLocalIsRefused() {
        assertThatThrownBy(() -> SonosSettings.parse(raw(true, "239.255.255.250")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("sonos.mdns-group must be a link-local multicast address, as mDNS is");
    }

    @Test
    void withMdnsOffTheGroupIsIgnoredWhateverItIs() {
        assertThat(SonosSettings.parse(raw(false, "not an address")).mdnsGroup()).isNull();
        assertThat(SonosSettings.parse(raw(false, null)).mdnsGroup()).isNull();
        assertThat(SonosSettings.parse(raw(false, "224.0.0.251")).mdnsGroup()).isNull();
    }
}
