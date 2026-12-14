package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** Names are compared label by label on raw bytes, folding ASCII case and nothing else. */
class DnsNameTest {

    private static DnsName of(String... labels) {
        return new DnsName(List.of(labels), 0);
    }

    @Test
    void theServiceNameIsExactlyThreeLabelsWhateverTheirAsciiCase() {
        assertThat(of("_sonos", "_tcp", "local").isService()).isTrue();
        assertThat(of("_SoNoS", "_TCP", "LOCAL").isService()).isTrue();
        assertThat(of("_sonos", "_tcp").isService()).isFalse();
        assertThat(of("a", "_sonos", "_tcp", "local").isService()).isFalse();
        assertThat(of("_sonos", "_udp", "local").isService()).isFalse();
        assertThat(of("_sonos", "_tcp", "lan").isService()).isFalse();
        assertThat(of("_sono", "_tcp", "local").isService()).isFalse();
    }

    @Test
    void anInstanceIsOneLabelThenTheServiceName() {
        assertThat(of("anything at all", "_sonos", "_tcp", "local").isInstance()).isTrue();
        assertThat(of("a.b", "_Sonos", "_Tcp", "Local").isInstance()).isTrue();
        assertThat(of("_sonos", "_tcp", "local").isInstance()).isFalse();
        assertThat(of("a", "b", "_sonos", "_tcp", "local").isInstance()).isFalse();
        assertThat(of("a", "_sonos", "_tcp", "lan").isInstance()).isFalse();
        assertThat(of("a", "_sonos", "_tcp").isInstance()).isFalse();
    }

    @Test
    void theFirstLabelKeepsItsCase() {
        String label = FakeIds.PLAYER_1 + "@Room";
        assertThat(of(label, "_sonos", "_tcp", "local").first()).isEqualTo(label);
    }

    @Test
    void twoNamesHaveTheSameKeyOnlyIfTheirLabelsAreEqualIgnoringAsciiCase() {
        assertThat(of("Abc", "d").key()).isEqualTo(of("aBC", "D").key());
        assertThat(of("ab", "c").key()).isNotEqualTo(of("a", "bc").key());
        assertThat(of("a").key()).isNotEqualTo(of("a", "").key());
    }

    @Test
    void onlyAsciiCapitalsAreLowered() {
        assertThat(DnsName.asciiLower("ABCXYZ abcxyz 019")).isEqualTo("abcxyz abcxyz 019");
        assertThat(DnsName.asciiLower("@[`{")).isEqualTo("@[`{");
        assertThat(DnsName.asciiLower("İıKÉ")).isEqualTo("İıKÉ");
    }

    @Test
    void aNamePrintsNothingButTheNumberOfItsLabels() {
        assertThat(of("secret", "name").toString()).isEqualTo("DnsName[labels=2]");
    }
}
