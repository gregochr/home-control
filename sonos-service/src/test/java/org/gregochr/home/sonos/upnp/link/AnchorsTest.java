package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.HashSet;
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
    private final Anchors anchors = new Anchors();

    private static PlayerId lowest(Set<PlayerId> among) {
        return among.stream().min(Comparator.comparing(PlayerId::hashed)).orElseThrow();
    }

    private Set<PlayerId> everyone() {
        return new HashSet<>(topology.players().stream().map(Player::id).toList());
    }

    @Test
    void theFirstAnchorIsTheOnlinePlayerWithTheLowestHashedId() {
        Set<PlayerId> all = everyone();
        assertThat(anchors.of(topology, all::contains).orElseThrow().id()).isEqualTo(lowest(all));
    }

    @Test
    void offlinePlayersAreNeverTheAnchor() {
        Set<PlayerId> online = Set.of(FakeIds.player(2), FakeIds.player(4));
        assertThat(anchors.of(topology, online::contains).orElseThrow().id()).isEqualTo(lowest(online));
        assertThat(new Anchors().of(topology, Set.of(FakeIds.player(3))::contains).orElseThrow().id())
            .isEqualTo(FakeIds.player(3));
    }

    @Test
    void noOnlinePlayerMeansNoAnchor() {
        assertThat(anchors.of(topology, id -> false)).isEmpty();
        assertThat(anchors.of(new Topology(List.of(), List.of(), List.of(), List.of()), id -> true)).isEmpty();
    }

    @Test
    void theAnchorStaysWhenAPlayerWithALowerIdComesOnline() {
        Set<PlayerId> all = everyone();
        PlayerId lowest = lowest(all);
        Set<PlayerId> online = new HashSet<>(all);
        online.remove(lowest);
        PlayerId first = anchors.of(topology, online::contains).orElseThrow().id();
        assertThat(first).isNotEqualTo(lowest);
        online.add(lowest);
        assertThat(anchors.of(topology, online::contains).orElseThrow().id()).isEqualTo(first);
    }

    @Test
    void theAnchorMovesOnlyWhenItGoesOfflineAndDoesNotMoveBackWhenItReturns() {
        Set<PlayerId> all = everyone();
        PlayerId first = anchors.of(topology, all::contains).orElseThrow().id();
        Set<PlayerId> without = new HashSet<>(all);
        without.remove(first);
        PlayerId second = anchors.of(topology, without::contains).orElseThrow().id();
        assertThat(second).isEqualTo(lowest(without));
        assertThat(anchors.of(topology, all::contains).orElseThrow().id()).isEqualTo(second);
    }

    @Test
    void theAnchorMovesWhenItLeavesTheHousehold() {
        Set<PlayerId> all = everyone();
        PlayerId first = anchors.of(topology, all::contains).orElseThrow().id();
        Set<PlayerId> remaining = new HashSet<>(all);
        remaining.remove(first);
        Topology without = new Topology(topology.players().stream().filter(player -> !player.id().equals(first))
            .toList(), List.of(), List.of(), List.of());
        assertThat(anchors.of(without, all::contains).orElseThrow().id()).isEqualTo(lowest(remaining));
    }

    @Test
    void anAnchorThatWentOfflineWithNobodyElseOnlineIsForgottenSoTheNextOnlinePlayerIsTheAnchor() {
        PlayerId first = anchors.of(topology, everyone()::contains).orElseThrow().id();
        assertThat(anchors.of(topology, id -> false)).isEmpty();
        Set<PlayerId> others = everyone();
        others.remove(first);
        assertThat(anchors.of(topology, others::contains).orElseThrow().id()).isEqualTo(lowest(others));
    }
}
