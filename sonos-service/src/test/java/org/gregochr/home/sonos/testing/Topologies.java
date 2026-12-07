package org.gregochr.home.sonos.testing;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/** Small topologies for tests of the link. */
public final class Topologies {

    private Topologies() {
    }

    /**
     * A topology of the numbered fake players, each its own group, at the given loopback ports (a player with no
     * entry gets port 1400).
     */
    public static Topology of(long readSeq, Map<Integer, Integer> ports, int... numbers) {
        List<Player> players = new ArrayList<>();
        List<Group> groups = new ArrayList<>();
        for (int number : numbers) {
            PlayerId id = FakeIds.player(number);
            int port = ports.getOrDefault(number, 1400);
            players.add(new Player(id, "Room " + number, new InetSocketAddress(InetAddress.getLoopbackAddress(), port),
                1));
            groups.add(new Group(id, List.of(id)));
        }
        return new Topology(players, groups, List.of(), List.of(), readSeq);
    }

    /** A topology of the numbered fake players all on port 1400. */
    public static Topology of(long readSeq, int... numbers) {
        return of(readSeq, Map.of(), numbers);
    }

    /** The same players in one group coordinated by the first. */
    public static Topology grouped(long readSeq, int... numbers) {
        return grouped(readSeq, Map.of(), numbers);
    }

    /** The same, at the given loopback ports. */
    public static Topology grouped(long readSeq, Map<Integer, Integer> ports, int... numbers) {
        Topology flat = of(readSeq, ports, numbers);
        List<PlayerId> ids = flat.players().stream().map(Player::id).toList();
        return new Topology(flat.players(), List.of(new Group(ids.get(0), ids)), List.of(), List.of(), readSeq);
    }
}
