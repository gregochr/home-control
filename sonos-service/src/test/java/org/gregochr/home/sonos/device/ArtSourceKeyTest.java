package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** The key a fetch is held and cached under: a speaker or an outside host, never confusable. */
class ArtSourceKeyTest {

    private static final OutsideHost HOST = new OutsideHost("art.example.com");
    private static final OutsideHost OTHER = new OutsideHost("other.example.com");

    @Test
    void equalSourcesAreEqualKeys() {
        assertThat(new ArtSourceKey.Host(HOST)).isEqualTo(new ArtSourceKey.Host(new OutsideHost("ART.example.com")));
        assertThat(new ArtSourceKey.Player(FakeIds.player(1))).isEqualTo(new ArtSourceKey.Player(FakeIds.player(1)));
        assertThat(new ArtSourceKey.Player(FakeIds.player(1)))
            .isNotEqualTo(new ArtSourceKey.Player(FakeIds.player(2)));
    }

    @Test
    void aHostAndAPlayerAreNeverTheSameKey() {
        ArtSourceKey host = new ArtSourceKey.Host(HOST);
        ArtSourceKey player = new ArtSourceKey.Player(FakeIds.player(1));

        assertThat(host).isNotEqualTo(player);
        assertThat(player).isNotEqualTo(host);
        assertThat(new ArtSourceKey.Host(OTHER)).isNotEqualTo(new ArtSourceKey.Host(HOST));
    }

    @Test
    void aKeyNeedsItsPart() {
        assertThatThrownBy(() -> new ArtSourceKey.Host(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ArtSourceKey.Player(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aHostKeyNeverShowsTheHost() {
        assertThat(new ArtSourceKey.Host(HOST).toString()).doesNotContain("example");
    }
}
