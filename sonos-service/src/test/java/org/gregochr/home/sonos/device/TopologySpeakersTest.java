package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class TopologySpeakersTest {

    private static InetAddress address(int number) {
        return InetAddress.ofLiteral("192.0.2." + number);
    }

    private static Player player(int number) {
        return new Player(FakeIds.player(number), "Room " + number, new InetSocketAddress(address(number), 1400), 1);
    }

    private static NonRoom bonded(int number, int with) {
        return new NonRoom(FakeIds.player(number), NonRoom.Kind.INVISIBLE,
            new InetSocketAddress(address(number), 1400), FakeIds.player(with));
    }

    @Test
    void anotherGroupsSpeakersBondedOnesIncludedAreNotThisRooms() {
        Topology two = new Topology(List.of(player(1), player(2)),
            List.of(new Group(FakeIds.player(1), List.of(FakeIds.player(1))),
                new Group(FakeIds.player(2), List.of(FakeIds.player(2)))),
            List.of(bonded(8, 1), bonded(9, 2)), List.of());

        assertThat(two.speakersWith(FakeIds.player(1))).containsExactlyInAnyOrder(address(1), address(8));
        assertThat(two.speakersWith(FakeIds.player(2))).containsExactlyInAnyOrder(address(2), address(9));
        assertThat(two.speakers()).hasSize(4);
    }
}
