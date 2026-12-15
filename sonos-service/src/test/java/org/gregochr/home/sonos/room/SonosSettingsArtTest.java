package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;
import org.junit.jupiter.api.Test;

/** {@code sonos.art.outside} and {@code sonos.art.outside-hosts}: the switch, and the list that fails closed. */
class SonosSettingsArtTest {

    private static ArtRules rules(SonosSettings.Raw.Art art) {
        return SonosSettings.parse(new SonosSettings.Raw(8781, 3400, 1905, "", List.of(), "", 3, 60, Map.of(), "",
            Duration.ofMinutes(10), Map.of(), Map.of(), true, "224.0.0.251", art)).artRules();
    }

    @Test
    void outsideArtDefaultsToAnyHost() {
        assertThat(rules(new SonosSettings.Raw.Art("any", List.of())).mode()).isEqualTo(OutsideMode.ANY);
        assertThat(rules(new SonosSettings.Raw.Art(null, null)).mode()).isEqualTo(OutsideMode.ANY);
        assertThat(rules(null).mode()).isEqualTo(OutsideMode.ANY);
        assertThat(rules(null).listed()).isEmpty();
    }

    @Test
    void offAndListedAreRead() {
        assertThat(rules(new SonosSettings.Raw.Art("off", List.of())).mode()).isEqualTo(OutsideMode.OFF);
        assertThat(rules(new SonosSettings.Raw.Art("Listed", List.of())).mode()).isEqualTo(OutsideMode.LISTED);
    }

    @Test
    void listedHostsAreCheckedByTheHostRulesAndLowerCased() {
        ArtRules listed = rules(new SonosSettings.Raw.Art("listed", List.of(" ART.example.com ", "img.example.net")));

        assertThat(listed.listed()).containsExactlyInAnyOrder(new OutsideHost("art.example.com"),
            new OutsideHost("img.example.net"));
    }

    @Test
    void anEmptyListedListMeansNoOutsideArtNeverAny() {
        ArtRules listed = rules(new SonosSettings.Raw.Art("listed", List.of()));

        assertThat(listed.outside("https://art.example.com/a.png")).isEmpty();
    }

    @Test
    void aWordOtherThanTheThreeIsRefusedNamingTheKey() {
        assertThatThrownBy(() -> rules(new SonosSettings.Raw.Art("some", List.of())))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sonos.art.outside");
    }

    @Test
    void aBadHostEntryStopsStartUpWithoutNamingIt() {
        for (String bad : new String[] {"127.0.0.1", "localhost", "*.example.com", "example.com/path", "", "  "}) {
            assertThatThrownBy(() -> rules(new SonosSettings.Raw.Art("listed", List.of("art.example.com", bad))))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sonos.art.outside-hosts")
                .hasMessageNotContaining(bad.isBlank() ? "\u0000" : bad);
        }
        assertThatThrownBy(() -> rules(new SonosSettings.Raw.Art("listed", Arrays.asList("art.example.com", null))))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("sonos.art.outside-hosts");
    }
}
