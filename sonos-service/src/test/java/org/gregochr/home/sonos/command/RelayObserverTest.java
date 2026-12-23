package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** What is logged of a relayed room, and what never is (docs/STEP-11.md 4 and 7). */
class RelayObserverTest {

    @Test
    void aRebufferAndHowTheConnectionEndedAreLoggedForARelayedRoomByItsKey() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1)); LogCapture log = new LogCapture(RelayObserver.class)) {
            relay.moved(1);

            relay.shows(1, TransportState.TRANSITIONING, relay.relayUri());
            relay.shows(1, TransportState.PLAYING, relay.relayUri());
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            relay.shows(1, TransportState.PLAYING, relay.relayUri());
            relay.stations.get(0).endings =
                List.of(new Ending(InetAddress.getByName("192.0.2.9"), EndReason.SHUTDOWN, 1),
                    new Ending(InetAddress.getLoopbackAddress(), EndReason.values()[0], 2));
            relay.shows(1, TransportState.TRANSITIONING, relay.relayUri());
            relay.shows(1, TransportState.STOPPED, relay.relayUri());

            assertThat(log.messages()).containsExactly(
                "A relayed room rebuffered room=room_1",
                "A relayed room stopped room=room_1 state=STOPPED connection=open",
                "A relayed room rebuffered room=room_1",
                "A relayed room stopped room=room_1 state=STOPPED connection=" + EndReason.values()[0].name());
        }
    }

    @Test
    void aRoomPlayingDirectlyLogsNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1)); LogCapture log = new LogCapture(RelayObserver.class)) {
            relay.playsDirectly(1);

            relay.shows(1, TransportState.TRANSITIONING, RelayRig.URI);
            relay.shows(1, TransportState.STOPPED, RelayRig.URI);

            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void noAddressIsInAnyLogThroughLearningMovingFailingAndHandingBack() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1)); LogCapture log = new LogCapture()) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            relay.reportsBack(1);
            relay.supervisor.giveBack(Duration.ofSeconds(6));
            relay.settle();

            assertThat(log.everything()).allSatisfy(line -> assertThat(line).doesNotContain("SECRET")
                .doesNotContain("/radio/").doesNotContain("stream.example.com").doesNotContain("sid=254"));
        }
    }
}
