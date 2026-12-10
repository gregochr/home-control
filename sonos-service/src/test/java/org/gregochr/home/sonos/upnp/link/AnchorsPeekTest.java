package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** A read of the anchor ({@code peek}) answers as a choice would, and never moves the anchor. */
class AnchorsPeekTest {

    private final Topology topology = Topologies.of(1, 1, 2, 3, 4);
    private final Anchors anchors = new Anchors();

    private static PlayerId lowest(Set<PlayerId> among) {
        return among.stream().min(Comparator.comparing(PlayerId::hashed)).orElseThrow();
    }

    private Set<PlayerId> everyone() {
        return new HashSet<>(topology.players().stream().map(Player::id).toList());
    }

    @Test
    void aPeekBeforeAnyChoiceAnswersWithTheLowestOnlineAndRemembersNothing() {
        Set<PlayerId> all = everyone();
        Set<PlayerId> withoutLowest = new HashSet<>(all);
        withoutLowest.remove(lowest(all));

        PlayerId peeked = anchors.peek(topology, withoutLowest::contains).orElseThrow().id();

        assertThat(peeked).isEqualTo(lowest(withoutLowest));
        assertThat(anchors.of(topology, all::contains).orElseThrow().id())
            .as("nothing was remembered, so the lowest is chosen").isEqualTo(lowest(all));
    }

    @Test
    void aPeekWhileTheAnchorIsOfflineDoesNotMoveItSoItStaysWhenItReturns() {
        Set<PlayerId> all = everyone();
        PlayerId first = anchors.of(topology, all::contains).orElseThrow().id();
        Set<PlayerId> without = new HashSet<>(all);
        without.remove(first);

        assertThat(anchors.peek(topology, without::contains).orElseThrow().id()).isEqualTo(lowest(without));

        assertThat(anchors.of(topology, all::contains).orElseThrow().id()).isEqualTo(first);
    }

    @Test
    void aPeekKeepsTheCurrentAnchorWhileItIsOnline() {
        Set<PlayerId> all = everyone();
        Set<PlayerId> withoutLowest = new HashSet<>(all);
        withoutLowest.remove(lowest(all));
        PlayerId first = anchors.of(topology, withoutLowest::contains).orElseThrow().id();

        assertThat(anchors.peek(topology, all::contains).orElseThrow().id()).isEqualTo(first);
    }

    @Test
    void aPeekWithNobodyOnlineIsEmptyAndDoesNotForgetTheAnchor() {
        Set<PlayerId> all = everyone();
        PlayerId first = anchors.of(topology, all::contains).orElseThrow().id();

        assertThat(anchors.peek(topology, id -> false)).isEmpty();
        assertThat(anchors.peek(new Topology(List.of(), List.of(), List.of(), List.of()), id -> true)).isEmpty();

        assertThat(anchors.of(topology, all::contains).orElseThrow().id()).isEqualTo(first);
    }
}
