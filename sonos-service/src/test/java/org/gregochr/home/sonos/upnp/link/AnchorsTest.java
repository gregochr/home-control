package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

class AnchorsTest {

    private final Topology topology = Topologies.of(1, 1, 2, 3, 4);

    private static PlayerId lowest(Set<PlayerId> among) {
        return among.stream().min(Comparator.comparing(PlayerId::hashed)).orElseThrow();
    }

    @Test
    void theAnchorIsTheOnlinePlayerWithTheLowestHashedId() {
        Set<PlayerId> all = Set.copyOf(topology.players().stream().map(Player::id).toList());
        assertThat(Anchors.of(topology, all::contains).orElseThrow().id()).isEqualTo(lowest(all));
    }

    @Test
    void offlinePlayersAreNeverTheAnchor() {
        Set<PlayerId> online = Set.of(FakeIds.player(2), FakeIds.player(4));
        assertThat(Anchors.of(topology, online::contains).orElseThrow().id()).isEqualTo(lowest(online));
        Set<PlayerId> one = Set.of(FakeIds.player(3));
        assertThat(Anchors.of(topology, one::contains).orElseThrow().id()).isEqualTo(FakeIds.player(3));
    }

    @Test
    void noOnlinePlayerMeansNoAnchor() {
        assertThat(Anchors.of(topology, id -> false)).isEmpty();
        assertThat(Anchors.of(new Topology(List.of(), List.of(), List.of(), List.of()), id -> true)).isEmpty();
    }
}
