package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.BACK;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.anHourOn;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.ends;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.givenBack;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.later;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.room;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.speaker;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.List;

import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * A room that says it plays our relay's address with no listener of its own for 30 s, its debt long paid
 * (docs/STEP-11.md 3.5; assumed: such a speaker has not been seen on a real one).
 */
class RelayLostListenerTest {

    @Test
    void thirtySecondsWithNobodyOnTheLineAndItIsGivenItsStationNotBefore() throws Exception {
        try (RelayRig relay = anHourOn()) {
            ends(relay, EndReason.WRITE_STUCK);
            // A dropped listener is seen at once; this one ended some other way.
            relay.stations.get(0).endings = List.of();

            later(relay, 30);
            assertThat(relay.loads()).isEmpty();
            later(relay, 8);

            assertThat(givenBack(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aListenerThatIsBackBeforeTheSendHasNothingSent() throws Exception {
        try (RelayRig relay = anHourOn()) {
            relay.stations.get(0).connected = false;
            later(relay, 28);
            relay.stations.get(0).connected = true;

            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aShortAbsenceStartsTheThirtySecondsAgain() throws Exception {
        try (RelayRig relay = anHourOn()) {
            for (int turn = 0; turn < 3; turn++) {
                relay.stations.get(0).connected = false;
                later(relay, 20);
                relay.stations.get(0).connected = true;
                later(relay, 4);
            }

            assertThat(relay.loads()).isEmpty();
            assertThat(room(relay).owed).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(value = TransportState.class, names = {"STOPPED", "PAUSED"})
    void foundStoppedByTheReadAfterItHungUpItselfIsAPersonsStopWhoseReportWasLost(TransportState found)
            throws Exception {
        try (RelayRig relay = anHourOn()) {
            ends(relay, EndReason.CLIENT_CLOSED);
            // No report says so: only the read can.
            relay.rig.sonos.transportOf(1, found);

            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
            assertThat(room(relay).owed).isNull();
            if (found == TransportState.STOPPED) {
                assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
            }
        }
    }

    @Test
    void aRoomOnItsStationsOwnAddressIsNeverLoadedByThisRule() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();
            // No station is learned, so it stays on its own.
            later(relay, 120);

            assertThat(givenBack(relay)).isEmpty();
        }
    }

    @Test
    void anotherRoomsListenerOnTheSameStationSaysNothingOfThisOne() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            // Each speaker at an address of its own.
            Topology now = relay.rig.sonos.topology().orElseThrow();
            List<Player> players = now.players().stream().map(player -> new Player(player.id(), player.roomName(),
                new InetSocketAddress(InetAddress.ofLiteral("192.0.2." + FakeNumbers.of(player)), 1400),
                player.bootSeq())).toList();
            relay.rig.sonos.publish(
                new Topology(players, now.groups(), now.nonRooms(), now.vanished(), now.readSeq() + 1));
            relay.moved(1);
            relay.moved(2);
            relay.tick();
            later(relay, 30);
            relay.rig.sonos.clearCalls();
            InetAddress other = relay.rig.sonos.topology().orElseThrow().player(RelayScript.player(2)).orElseThrow()
                .address().getAddress();
            assertThat(other).isNotEqualTo(speaker(relay));

            relay.stations.get(0).listensFrom(other);
            relay.stations.get(0).connectedFrom(other);
            later(relay, 40);

            assertThat(relay.loads()).first().isEqualTo(BACK);
            assertThat(relay.loads()).noneMatch(load -> load.startsWith("load(2"));
        }
    }
}
