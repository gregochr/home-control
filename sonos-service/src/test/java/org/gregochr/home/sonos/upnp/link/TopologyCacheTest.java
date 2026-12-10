package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

class TopologyCacheTest {

    private final List<Topology> told = new ArrayList<>();
    private final TopologyCache cache = new TopologyCache(told::add);

    @Test
    void readsAreNumberedInOrder() {
        long first = cache.startRead();
        long second = cache.startRead();
        assertThat(second).isGreaterThan(first);
    }

    @Test
    void theFirstOfferIsPublishedAndTold() {
        assertThat(cache.current()).isEmpty();
        Topology topology = Topologies.of(cache.startRead(), 1);
        assertThat(cache.offer(topology)).isTrue();
        assertThat(cache.current()).contains(topology);
        assertThat(told).containsExactly(topology);
    }

    @Test
    void anOlderReadNeverOverwritesANewerOne() {
        long older = cache.startRead();
        long newer = cache.startRead();
        Topology newerTopology = Topologies.of(newer, 1, 2);
        assertThat(cache.offer(newerTopology)).isTrue();
        assertThat(cache.offer(Topologies.of(older, 1))).isFalse();
        assertThat(cache.current()).contains(newerTopology);
        assertThat(told).containsExactly(newerTopology);
    }

    @Test
    void theSameReadTwiceIsPublishedOnce() {
        Topology topology = Topologies.of(cache.startRead(), 1);
        assertThat(cache.offer(topology)).isTrue();
        assertThat(cache.offer(topology)).isFalse();
        assertThat(told).hasSize(1);
    }

    @Test
    void aBootstrapAddressServesUntilATopologyIsPublished() {
        InetSocketAddress address = new InetSocketAddress(Ip.doc(7), 1400);
        cache.bootstrap(FakeIds.player(3), address, cache.startRead());
        assertThat(cache.addressOf(FakeIds.player(3))).contains(address);
        assertThat(cache.addressOf(FakeIds.player(1))).isEmpty();
        cache.offer(Topologies.of(cache.startRead(), 1));
        assertThat(cache.addressOf(FakeIds.player(3))).isEmpty();
    }

    @Test
    void aPublishedPlayersAddressComesFromTheTopology() {
        Topology topology = Topologies.of(cache.startRead(), 1);
        cache.offer(topology);
        Optional<InetSocketAddress> address = cache.addressOf(FakeIds.player(1));
        assertThat(address).contains(topology.players().get(0).address());
    }

    @Test
    void aFreshBootstrapAddressWinsOverTheTopologysUntilTheNextPublicationClearsIt() {
        Topology topology = Topologies.of(cache.startRead(), 1);
        cache.offer(topology);
        InetSocketAddress moved = new InetSocketAddress(Ip.doc(8), 1400);
        cache.bootstrap(FakeIds.player(1), moved, cache.startRead());
        assertThat(cache.addressOf(FakeIds.player(1))).contains(moved);
        cache.offer(Topologies.of(cache.startRead(), 1));
        assertThat(cache.addressOf(FakeIds.player(1))).contains(topology.players().get(0).address());
    }

    @Test
    void aConfirmationThatLandsAfterANewerPublicationDoesNotOverrideIt() {
        long confirmedFor = cache.startRead();
        Topology topology = Topologies.of(cache.startRead(), 1);
        cache.offer(topology);
        InetSocketAddress stale = new InetSocketAddress(Ip.doc(8), 1400);

        cache.bootstrap(FakeIds.player(1), stale, confirmedFor);
        cache.bootstrap(FakeIds.player(3), stale, confirmedFor);

        assertThat(cache.addressOf(FakeIds.player(1))).contains(topology.players().get(0).address());
        assertThat(cache.addressOf(FakeIds.player(3))).isEmpty();
        assertThat(cache.confirmedCount()).as("a confirmation no newer than the topology is not kept").isZero();
    }

    @Test
    void aConfirmationAndAPublicationInEitherOrderLeaveTheNewerOfTheTwoServing() {
        InetSocketAddress moved = new InetSocketAddress(Ip.doc(8), 1400);
        long first = cache.startRead();
        cache.bootstrap(FakeIds.player(1), moved, first);
        assertThat(cache.addressOf(FakeIds.player(1))).contains(moved);

        Topology topology = Topologies.of(cache.startRead(), 1);
        cache.offer(topology);
        assertThat(cache.addressOf(FakeIds.player(1))).as("the read it was found for published")
            .contains(topology.players().get(0).address());

        InetSocketAddress movedAgain = new InetSocketAddress(Ip.doc(9), 1400);
        cache.bootstrap(FakeIds.player(1), movedAgain, cache.startRead());
        assertThat(cache.addressOf(FakeIds.player(1))).as("a later confirmation").contains(movedAgain);
    }

    @Test
    void aConfirmationAnOlderPublicationLandsBeforeStillServesUntilItsOwnReadPublishes() {
        InetSocketAddress moved = new InetSocketAddress(Ip.doc(8), 1400);
        long slowRead = cache.startRead();
        long confirmedFor = cache.startRead();
        cache.bootstrap(FakeIds.player(1), moved, confirmedFor);

        Topology slow = Topologies.of(slowRead, 1);
        cache.offer(slow);
        assertThat(cache.addressOf(FakeIds.player(1))).as("the older read does not outrank it").contains(moved);

        cache.offer(Topologies.of(confirmedFor + 1, 1));
        assertThat(cache.addressOf(FakeIds.player(1))).contains(slow.players().get(0).address());
    }

    @Test
    void aFailedReadForgetsItsConfirmationButNotANewerOne() {
        InetSocketAddress moved = new InetSocketAddress(Ip.doc(8), 1400);
        InetSocketAddress newer = new InetSocketAddress(Ip.doc(9), 1400);
        long failed = cache.startRead();
        cache.bootstrap(FakeIds.player(3), moved, failed);
        assertThat(cache.confirmedCount()).isEqualTo(1);
        cache.forget(FakeIds.player(3), failed);
        assertThat(cache.addressOf(FakeIds.player(3))).isEmpty();
        assertThat(cache.confirmedCount()).isZero();

        cache.bootstrap(FakeIds.player(3), newer, cache.startRead());
        cache.forget(FakeIds.player(3), failed);
        assertThat(cache.addressOf(FakeIds.player(3))).contains(newer);
        assertThat(cache.confirmedCount()).isEqualTo(1);
    }

    @Test
    void forgettingAnUnknownPlayerChangesNothing() {
        cache.forget(FakeIds.player(3), cache.startRead());
        assertThat(cache.addressOf(FakeIds.player(3))).isEmpty();
    }

    @Test
    void aConfirmationForTheSameReadAsTheTopologyDoesNotOutrankIt() {
        long read = cache.startRead();
        Topology topology = Topologies.of(read, 1);
        cache.offer(topology);
        cache.bootstrap(FakeIds.player(1), new InetSocketAddress(Ip.doc(8), 1400), read);
        assertThat(cache.addressOf(FakeIds.player(1))).contains(topology.players().get(0).address());
        assertThat(cache.confirmedCount()).as("the same read: not kept").isZero();
    }

    @Test
    void aConfirmationIsOutrankedByTheTopologyItsOwnReadPublishes() {
        InetSocketAddress moved = new InetSocketAddress(Ip.doc(8), 1400);
        long read = cache.startRead();
        cache.bootstrap(FakeIds.player(1), moved, read);
        assertThat(cache.addressOf(FakeIds.player(1))).contains(moved);
        Topology topology = Topologies.of(read, 1);
        cache.offer(topology);
        assertThat(cache.addressOf(FakeIds.player(1))).contains(topology.players().get(0).address());
    }
}
