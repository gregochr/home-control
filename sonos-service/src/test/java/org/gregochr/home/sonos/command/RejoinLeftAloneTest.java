package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RejoinRig.NOTHING;
import static org.gregochr.home.sonos.command.RejoinRig.night;
import static org.gregochr.home.sonos.command.RejoinRig.reasons;
import static org.gregochr.home.sonos.command.RejoinRig.FIRST;
import static org.gregochr.home.sonos.command.RejoinRig.SECOND;

import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A room left alone after a speaker rejoined: a command, a ramp, mute, lost notes and time (STEP-11 11.2). */
class RejoinLeftAloneTest {

    // Condition 1: the pair re-formed around the speaker that was playing.

    @Test
    void aPauseAcceptedBeforeTheStopAndStillWaitingLeavesTheRoom() throws Exception {
        assertThat(night(rig -> rig.relay.counts.accepted(Set.of(RejoinRig.id(SECOND))), RejoinRig::rejoin))
            .containsExactly("commanded");
    }

    @Test
    void aPauseBetweenTheStopAndTheRestartLeavesTheRoom() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.run(1);
            rig.relay.counts.accepted(Set.of(RejoinRig.id(FIRST)));
        })).containsExactly("commanded");
    }

    @Test
    void aPlayOfAnotherFavouriteStillWaitingLeavesTheRoom() throws Exception {
        assertThat(night(rig -> rig.relay.counts.acceptedPlay(Set.of(RejoinRig.id(SECOND)), "another"),
            RejoinRig::rejoin)).containsExactly("commanded");
    }

    // Condition 4: no ramp covered the room.

    @Test
    void aRampRunningNowLeavesTheRoom() throws Exception {
        assertThat(night(rig -> {
            rig.relay.ramp = true;
            rig.run(1);
        }, RejoinRig::rejoin)).containsExactly("ramp");
    }

    @Test
    void aRampAcceptedAfterTheStopLeavesTheRoom() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.relay.ramp = true;
        })).containsExactly("ramp");
    }

    @Test
    void aRampEndedFiftyNineSecondsBeforeTheStopLeavesTheRoom() throws Exception {
        assertThat(night(rig -> {
            rig.relay.ramp = true;
            rig.run(1);
            rig.relay.ramp = false;
            rig.run(59);
        }, RejoinRig::rejoin)).containsExactly("ramp");
    }

    @Test
    void aRampEndedSixtyOneSecondsBeforeTheStopIsForgotten() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.relay.ramp = true;
            rig.run(1);
            rig.relay.ramp = false;
            rig.run(61);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void aRampStartedWhileTheClaimWaitsToSettleLeavesTheRoom() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.run(2);
            rig.relay.ramp = true;
        })).containsExactly("ramp");
    }

    // Condition 5: not muted, and its mute and volume known.

    @Test
    void aMutedSpeakerIsNotStartedAgain() throws Exception {
        assertThat(night(rig -> rig.rendering(SECOND, null, true), RejoinRig::rejoin))
            .containsExactly("muted-or-unknown");
    }

    @ParameterizedTest
    @ValueSource(strings = {"volume", "mute"})
    void aSpeakerWhoseMuteOrVolumeIsNotKnownIsNotStartedAgain(String unknown) throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.rendering(SECOND, "volume".equals(unknown) ? null : 20, "mute".equals(unknown) ? null : false);
            rig.play();
            rig.rig().sonos.loadedOf(SECOND, RelayRig.URI, RelayRig.TRACK);
            rig.relay.shows(SECOND, TransportState.PLAYING, RelayRig.URI);
            rig.relay.tick();
            rig.relay.reportsBack(SECOND);
            rig.relay.tick();
            rig.rig().sonos.clearCalls();

            rig.rejoin();
            rig.run(20);

            assertThat(rig.writes()).isEmpty();
            assertThat(reasons(log)).containsExactly("muted-or-unknown");
        }
    }

    @Test
    void whatWasNotedOfASpeakerIsDroppedWhenItGoesOffline() throws Exception {
        assertThat(night(rig -> {
            rig.rig().sonos.statusOf(SECOND, false, false);
            rig.rig().sonos.statusChanged(SECOND);
            rig.rig().sonos.statusOf(SECOND, true, false);
        }, RejoinRig::rejoin)).containsExactly("not-playing-on-the-relay");
    }

    @Test
    void aStatusChangeThatLeavesItOnlineKeepsWhatWasNoted() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.statusChanged(SECOND);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void whatWasNotedOfASpeakerIsDroppedWhenItLeavesTheHousehold() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            rig.publish(rig.topology(List.of(), List.of(), List.of()));
            rig.publish(rig.apart());
            rig.rejoin();

            rig.run(20);

            assertThat(rig.writes()).isEmpty();
            assertThat(reasons(log)).containsExactly("not-playing-on-the-relay");
        }
    }

    @Test
    void aTopologyOlderThanTheLastIsIgnored() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            var old = rig.paired();
            rig.publish(rig.apart());
            rig.playsOnTheRelay();
            rig.connectionEnds();
            rig.publish(old);

            rig.run(5);

            assertThat(rig.writes()).isEmpty();
        }
    }

    // Condition 6 and 7.

    @Test
    void theFirstSpeakerAlreadyPlayingIsLeftAlone() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.state(FIRST, TransportState.PLAYING, "x-sonosapi-spotify:track?sid=9");
        })).containsExactly("heard-playing");
    }

    @Test
    void aMomentOfPlayingWithinTheThreeSecondsEndsTheClaimForGood() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.run(1);
            rig.state(FIRST, TransportState.PLAYING, null);
            rig.state(FIRST, TransportState.STOPPED, null);
        })).containsExactly("heard-playing");
    }

    @Test
    void aSpeakerThatPlaysUnheardIsSeenByTheDirectRead() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.rig().sonos.transportOf(FIRST, TransportState.PLAYING);
        })).containsExactly("no-longer-stopped");
    }

    @Test
    void aSpeakerPausedUnheardIsSeenByTheDirectRead() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.rig().sonos.transportOf(FIRST, TransportState.PAUSED);
        })).containsExactly("no-longer-stopped");
    }

    @Test
    void sixtyOneSecondsAfterTheStopIsTooLate() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.online(FIRST, false);
            rig.rejoin();
            rig.lookOnly(61);
            rig.online(FIRST, true);
        })).containsExactly("too-late");
    }

    @Test
    void sixtySecondsAfterTheStopIsStillInTime() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.online(FIRST, false);
            rig.rejoin();
            rig.lookOnly(59);
            rig.online(FIRST, true);

            rig.run(1);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void aPairThatBreaksAgainBeforeTheRestartIsLeftAlone() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            rig.run(1);
            rig.publish(rig.apart());
        })).containsExactly("regrouped");
    }

    @Test
    void anotherRoomJoiningThePairBeforeTheRestartLeavesIt() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            var paired = rig.paired();
            rig.publish(rig.topology(List.of(paired.players().get(0), RejoinRig.player(3, "Kitchen",
                java.net.InetAddress.ofLiteral("127.0.0.13"))), List.of(RejoinRig.group(FIRST, 3)),
                paired.nonRooms()));
        })).containsExactly("regrouped");
    }
}
