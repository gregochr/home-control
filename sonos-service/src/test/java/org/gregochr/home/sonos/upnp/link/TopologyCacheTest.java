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
        cache.bootstrap(FakeIds.player(3), address);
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
        cache.bootstrap(FakeIds.player(1), moved);
        assertThat(cache.addressOf(FakeIds.player(1))).contains(moved);
        cache.offer(Topologies.of(cache.startRead(), 1));
        assertThat(cache.addressOf(FakeIds.player(1))).contains(topology.players().get(0).address());
    }
}
