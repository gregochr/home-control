package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RejoinRig.NOTHING;
import static org.gregochr.home.sonos.command.RejoinRig.night;
import static org.gregochr.home.sonos.command.RejoinRig.reasons;
import static org.gregochr.home.sonos.command.RejoinRig.FIRST;
import static org.gregochr.home.sonos.command.RejoinRig.FIRST_ADDRESS;
import static org.gregochr.home.sonos.command.RejoinRig.ROOM;
import static org.gregochr.home.sonos.command.RejoinRig.SECOND;
import static org.gregochr.home.sonos.command.RejoinRig.SECOND_ADDRESS;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.device.NonRoom;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** When a room stopped by a speaker rejoining is left alone, and which condition says so (STEP-11 11.2). */
class RejoinRefusedTest {

    // Condition 1: the pair re-formed around the speaker that was playing.

    @Test
    void aSpeakerThatShareItsGroupWithAnotherRoomIsNotThePair() throws Exception {
        assertThat(night(rig -> {
            var apart = rig.apart();
            rig.publish(rig.topology(List.of(apart.players().get(0), RejoinRig.player(3, "Kitchen",
                java.net.InetAddress.ofLiteral("127.0.0.13"))), List.of(RejoinRig.group(SECOND, 3)), List.of()));
        }, RejoinRig::rejoin)).containsExactly("not-the-pair-alone");
    }

    @Test
    void aSpeakerThatLedNoGroupOfItsOwnIsNotThePair() throws Exception {
        assertThat(night(rig -> {
            var apart = rig.apart();
            rig.publish(rig.topology(List.of(apart.players().get(0), RejoinRig.player(3, "Kitchen",
                java.net.InetAddress.ofLiteral("127.0.0.13"))), List.of(RejoinRig.group(3, SECOND)), List.of()));
        }, RejoinRig::rejoin)).containsExactly("not-the-pair-alone");
    }

    @Test
    void aSpeakerPairedInTheAppWithOneThatWasARoomIsNotThePairReForming() throws Exception {
        assertThat(night(rig -> {
            var apart = rig.apart();
            rig.publish(rig.topology(List.of(apart.players().get(0), RejoinRig.player(FIRST, ROOM, FIRST_ADDRESS)),
                List.of(RejoinRig.group(SECOND), RejoinRig.group(FIRST)), List.of()));
        }, RejoinRig::rejoin)).containsExactly("not-the-pair-alone");
    }

    @Test
    void aGroupOfTheReturningSpeakerWithAnotherRoomInItIsNotThePair() throws Exception {
        assertThat(night(NOTHING, rig -> {
            var paired = rig.paired();
            rig.connectionEnds();
            rig.publish(rig.topology(List.of(paired.players().get(0), RejoinRig.player(3, "Kitchen",
                java.net.InetAddress.ofLiteral("127.0.0.13"))), List.of(RejoinRig.group(FIRST, 3)),
                paired.nonRooms()));
        })).containsExactly("not-the-pair-alone");
    }

    @Test
    void aSatelliteIsNotAPairReForming() throws Exception {
        assertThat(night(NOTHING, rig -> {
            var paired = rig.paired();
            rig.connectionEnds();
            rig.publish(rig.topology(paired.players(), paired.groups(),
                List.of(RejoinRig.hidden(SECOND, NonRoom.Kind.SATELLITE, FIRST))));
        })).containsExactly("not-the-pair-alone");
    }

    @Test
    void aRoomOfAnotherKeyIsNotTheSameRoom() throws Exception {
        assertThat(night(NOTHING, rig -> {
            var paired = rig.paired();
            rig.connectionEnds();
            rig.publish(rig.topology(List.of(RejoinRig.player(FIRST, "Study", FIRST_ADDRESS)), paired.groups(),
                paired.nonRooms()));
        })).containsExactly("another-room");
    }

    @Test
    void theFirstTopologySinceStartUpProvesNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            var fresh = new RelayRig(org.gregochr.home.sonos.testing.SonosRig.empty());
            try {
                fresh.rig.sonos.publish(rig.paired());
                fresh.tick();
                assertThat(fresh.loads()).isEmpty();
                assertThat(reasons(log)).isEmpty();
            } finally {
                fresh.close();
            }
        }
    }

    // Condition 2: it was playing on the relay, and its own connection ended near the re-forming.

    @Test
    void aFavouritePlayedDirectlyIsNotAClaim() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.rendering(SECOND, 20, false);
            rig.play();
            rig.rig().sonos.loadedOf(SECOND, RelayRig.URI, null);
            rig.relay.shows(SECOND, TransportState.PLAYING, RelayRig.URI);
            rig.relay.tick();

            rig.publish(rig.paired());
            rig.run(20);

            assertThat(rig.writes().stream().filter(call -> call.startsWith("load(2"))).isEmpty();
            assertThat(reasons(log)).containsExactly("not-playing-on-the-relay");
        }
    }

    @Test
    void aConnectionThatNeverEndedProvesNothing() throws Exception {
        assertThat(night(NOTHING, rig -> rig.publish(rig.paired()))).containsExactly("connection-not-ended");
    }

    @Test
    void anotherSpeakersConnectionIsNotItsOwn() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.connectionEnds(FIRST_ADDRESS, EndReason.CLIENT_CLOSED);
            rig.publish(rig.paired());
        })).containsExactly("connection-not-ended");
    }

    @Test
    void aSpeakerStillListeningHasNotStopped() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.station().listensFrom(SECOND_ADDRESS);
            rig.rejoin();
        })).containsExactly("connection-not-ended");
    }

    @ParameterizedTest
    @EnumSource(value = EndReason.class, names = {"STATION_ENDED", "NO_AUDIO", "SHUTDOWN"})
    void aConnectionEndedByTheRelayIsNotTheSpeakersStop(EndReason reason) throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.connectionEnds(SECOND_ADDRESS, reason);
            rig.publish(rig.paired());
        })).containsExactly("connection-ended-otherwise");
    }

    @Test
    void aWriteThatStuckIsAStopToo() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.connectionEnds(SECOND_ADDRESS, EndReason.WRITE_STUCK);
            rig.publish(rig.paired());

            rig.run(5);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void aConnectionEndedElevenSecondsBeforeTheReFormingIsTooEarly() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.connectionEnds();
            rig.advance(Duration.ofSeconds(11));
            rig.publish(rig.paired());
        })).containsExactly("connection-not-ended");
    }

    @Test
    void aConnectionEndedTenSecondsBeforeIsNearEnough() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.connectionEnds();
            rig.advance(Duration.ofSeconds(10));
            rig.publish(rig.paired());

            rig.run(5);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void aConnectionEndedElevenSecondsAfterTheReFormingIsTooLate() throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.publish(rig.paired());
            rig.advance(Duration.ofSeconds(11));
            rig.connectionEnds();
        })).containsExactly("connection-ended-later");
    }

    @Test
    void aConnectionEndedTenSecondsAfterIsNearEnough() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.publish(rig.paired());
            rig.advance(Duration.ofSeconds(10));
            rig.connectionEnds();

            rig.run(5);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @Test
    void aSpeakerHeardStoppedLongBeforeItsConnectionEndedWasNotPlaying() throws Exception {
        assertThat(night(rig -> {
            rig.state(SECOND, TransportState.STOPPED, null);
            rig.run(11);
        }, RejoinRig::rejoin)).containsExactly("not-playing");
    }

    @Test
    void theNotificationsOfAHalfHourOutageArrivingTogetherStartNothing() throws Exception {
        assertThat(night(rig -> {
            // A stop pressed in the app during the outage: its connection ends then, unheard.
            rig.connectionEnds();
            rig.advance(Duration.ofMinutes(30));
        }, rig -> {
            rig.state(SECOND, TransportState.STOPPED, null);
            rig.publish(rig.paired());
        })).containsExactly("connection-not-ended");
    }

    @Test
    void aPrimaryPlayingWhenItVanishedThatReturnsStoppedStartsNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.publish(rig.paired());
            rig.rendering(FIRST, 20, false);
            rig.state(FIRST, TransportState.PLAYING, RelayRig.URI);
            rig.publish(rig.apart());
            rig.advance(Duration.ofHours(6));
            try (LogCapture log = new LogCapture()) {
                rig.publish(rig.paired());
                rig.state(FIRST, TransportState.STOPPED, null);
                rig.run(20);

                assertThat(rig.writes()).isEmpty();
                assertThat(reasons(log)).containsExactly("not-playing-on-the-relay");
            }
        }
    }

    @Test
    void aPauseReportedByTheSpeakerEndsWhatWasNoted() throws Exception {
        assertThat(night(rig -> rig.state(SECOND, TransportState.PAUSED, null), RejoinRig::rejoin))
            .containsExactly("not-playing-on-the-relay");
    }

    @Test
    void somethingElseChosenOnTheSpeakerEndsWhatWasNoted() throws Exception {
        assertThat(night(rig -> rig.state(SECOND, TransportState.PLAYING, "x-sonosapi-spotify:track?sid=9"),
            RejoinRig::rejoin)).containsExactly("not-playing-on-the-relay");
    }

    @ParameterizedTest
    @ValueSource(strings = {"x-rincon:RINCON_000000000000000001400", ""})
    void followingThePairOrShowingNothingKeepsWhatWasNoted(String media) throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.state(SECOND, TransportState.STOPPED, media);
            rig.relay.tick();
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly("load(2,relay,play)");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"paused", "elsewhere"})
    void aLateWordOfAPauseOrAnotherChoiceAfterTheReFormingEndsTheClaim(String word) throws Exception {
        assertThat(night(NOTHING, rig -> {
            rig.rejoin();
            if ("paused".equals(word)) {
                rig.state(SECOND, TransportState.PAUSED, null);
            } else {
                rig.state(SECOND, TransportState.PLAYING, "x-sonosapi-spotify:track?sid=9");
            }
        })).containsExactly("chose-something-else");
    }

    // Condition 3: nobody asked for anything.
}
