package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * A speaker that connects to the relay is not yet a room that plays: the check stays until the room reports
 * PLAYING, else the room is given its station's own address (docs/STEP-11.md 3.5).
 */
class RelayHeardTest {

    private static final String BACK = "load(1,own,play)";

    /** A room just moved to the relay, whose speaker has connected and has reported nothing since. */
    private static RelayRig moved() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.playsDirectly(1);
        relay.tick();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void after(RelayRig relay, int seconds) throws Exception {
        relay.advance(Duration.ofSeconds(seconds));
        relay.tick();
    }

    /** The speaker reports this state of what it is loaded with. */
    private static void reports(RelayRig relay, TransportState state) {
        relay.shows(1, state, relay.rig.sonos.mediaNow(1));
    }

    private static void assertGivenItsStation(RelayRig relay) {
        assertThat(relay.loads()).endsWith(BACK);
        assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
    }

    private static void assertLeftOnTheRelay(RelayRig relay) {
        assertThat(relay.loads()).doesNotContain(BACK);
        assertThat(relay.rig.sonos.mediaNow(1)).startsWith("x-rincon-mp3radio:");
    }

    @Test
    void aRoomThatStopsOnAStationItNeverPlayedIsGivenItsOwnAddressAndPlayed() throws Exception {
        try (RelayRig relay = moved()) {
            relay.stations.getFirst().connected = false;
            reports(relay, TransportState.STOPPED);

            after(relay, 5);

            assertGivenItsStation(relay);
            relay.reportsBack(1);
            after(relay, 60);
            assertThat(relay.loads()).containsOnlyOnce(BACK).doesNotContain("load(1,relay,play)");
        }
    }

    @Test
    void aRoomStillOpeningIsWaitedForAndThenGivenItsOwnAddress() throws Exception {
        try (RelayRig relay = moved()) {
            reports(relay, TransportState.TRANSITIONING);

            after(relay, 5);
            relay.advance(Duration.ofMillis(4_999));
            relay.tick();
            assertLeftOnTheRelay(relay);
            relay.advance(Duration.ofMillis(1));
            relay.tick();

            assertGivenItsStation(relay);
        }
    }

    @Test
    void aRoomThatReportsPlayingInTimeStaysAndALaterStopIsNotUndone() throws Exception {
        try (RelayRig relay = moved()) {
            reports(relay, TransportState.TRANSITIONING);
            after(relay, 8);
            reports(relay, TransportState.PLAYING);
            after(relay, 1);
            reports(relay, TransportState.STOPPED);

            after(relay, 10);

            assertLeftOnTheRelay(relay);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.STOPPED);
        }
    }

    @Test
    void aRoomThatPlayedAndStoppedBeforeTheCheckWasDueIsLeftStopped() throws Exception {
        try (RelayRig relay = moved()) {
            after(relay, 1);
            reports(relay, TransportState.PLAYING);
            reports(relay, TransportState.STOPPED);

            after(relay, 10);

            assertLeftOnTheRelay(relay);
        }
    }

    @Test
    void aRoomThatWasSeenPlayingAndIsPausedInTheAppIsGivenItsStationAndNotPlayed() throws Exception {
        try (RelayRig relay = moved()) {
            reports(relay, TransportState.PAUSED);

            after(relay, 5);
            after(relay, 10);

            assertThat(relay.loads()).containsExactly("load(1,own,keep)");
            assertThat(relay.rig.sonos.calls()).doesNotContain("play(1)");
        }
    }

    @Test
    void aRoomSomeoneHasSinceCommandedIsNotStarted() throws Exception {
        try (RelayRig relay = moved()) {
            relay.commands.transport(relay.rig.room(1).path().substring("rooms/".length()),
                TransportSpec.Action.PAUSE, "test");
            relay.settle();
            reports(relay, TransportState.STOPPED);

            after(relay, 5);
            after(relay, 10);

            assertLeftOnTheRelay(relay);
        }
    }

    @Test
    void aVolumePressDoesNotKeepARoomSilent() throws Exception {
        try (RelayRig relay = moved()) {
            relay.stations.getFirst().connected = false;
            relay.commands.volumeStep(relay.rig.room(1).path().substring("rooms/".length()),
                VolumeStepSpec.Direction.UP, "test");
            relay.settle();
            reports(relay, TransportState.STOPPED);

            after(relay, 5);

            assertGivenItsStation(relay);
        }
    }

    @Test
    void aRampDoesNotKeepARoomSilent() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1))) {
            relay.playsDirectly(1);
            relay.tick();
            relay.stations.getFirst().connected = false;
            relay.commands.ramp(relay.rig.room(1).path().substring("rooms/".length()), Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":20,"to":10,"durationMs":1000}"""), "test");
            relay.settle();
            relay.rig.sonos.clearCalls();
            reports(relay, TransportState.STOPPED);

            after(relay, 5);

            assertGivenItsStation(relay);
        }
    }

    @Test
    void aSpeakerThatIsFoundPlayingByReadingIsNotInterrupted() throws Exception {
        try (RelayRig relay = moved()) {
            after(relay, 5);
            after(relay, 5);
            after(relay, 60);

            assertLeftOnTheRelay(relay);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aPlayThroughTheRelayIsCheckedInTheSameWay() throws Exception {
        try (RelayRig relay = moved()) {
            reports(relay, TransportState.PLAYING);
            after(relay, 6);
            relay.rig.runQueued(1, relay.spec());
            reports(relay, TransportState.STOPPED);
            relay.rig.sonos.clearCalls();

            after(relay, 5);

            assertGivenItsStation(relay);
        }
    }
}
