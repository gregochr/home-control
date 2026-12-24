package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Music stopped by a speaker rejoining its pair is started again (docs/STEP-11.md section 11). */
class RejoinTest {

    private static final String RELAY_LOAD = "load(2,relay,play)";

    @ParameterizedTest
    @CsvSource({"true,true,relay", "true,false,relay", "false,true,relay", "false,false,relay",
        "true,true,other", "false,false,other", "true,false,nothing", "false,true,nothing"})
    void theNightOfTheReFormingStartsTheFavouriteOnThePairOnce(boolean endingFirst, boolean stopHeard,
                                                                String holding) throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            String relayUri = rig.relay.relayUri();
            if (endingFirst) {
                rig.connectionEnds();
            }
            if (stopHeard) {
                rig.state(RejoinRig.SECOND, TransportState.STOPPED, null);
            }
            rig.publish(rig.paired());
            if (!endingFirst) {
                rig.advance(Duration.ofSeconds(1));
                rig.connectionEnds();
            }
            String media = switch (holding) {
                case "relay" -> relayUri;
                case "other" -> "x-sonosapi-spotify:track?sid=9";
                default -> null;
            };
            rig.relay.rig.sonos.loadedOf(RejoinRig.FIRST, media, null);
            if (media != null) {
                rig.state(RejoinRig.FIRST, TransportState.STOPPED, media);
            }

            rig.run(20);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
            assertThat(rig.relay.rig.sonos.mediaNow(RejoinRig.FIRST)).isEqualTo(relayUri);
            assertThat(rig.relay.rig.sonos.transportNow(RejoinRig.FIRST)).isEqualTo(TransportState.PLAYING);
            assertThat(log.messages().stream().filter(line -> line.startsWith("A room stopped by a speaker rejoining")))
                .containsExactly("A room stopped by a speaker rejoining its pair was started again room=office");
            assertThat(log.messages().toString()).doesNotContain("127.0.0.1").doesNotContain("SECRET")
                .doesNotContain("RINCON");
            // The first restart is queued as the service's own reload: the earlier one is the move to the relay.
            assertThat(rig.relay.reloads()).hasSize(2);
        }
    }

    @Test
    void theRestartedRoomIsNotLeftOverAndStartUpRecoverySendsNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.relay.rig.sonos.loadedOf(RejoinRig.FIRST, rig.relay.relayUri(), null);
            // The first word of the first speaker names the address this run gave the second.
            rig.state(RejoinRig.FIRST, TransportState.STOPPED, rig.relay.relayUri());

            assertThat(rig.relay.plays.rooms().of(RejoinRig.id(RejoinRig.FIRST)).leftOver).isFalse();
            rig.run(2);

            assertThat(rig.loads()).isEmpty();
            rig.run(10);
            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void thePairHasToBeTheSameForThreeSecondsFirst() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();

            rig.run(2);
            assertThat(rig.writes()).isEmpty();

            rig.run(1);
            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void aChangeOfTheHiddenMembersStartsTheThreeSecondsAgain() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.run(2);
            var paired = rig.paired();
            rig.publish(rig.topology(paired.players(), paired.groups(), List.of(
                RejoinRig.hidden(RejoinRig.SECOND, org.gregochr.home.sonos.device.NonRoom.Kind.INVISIBLE,
                    RejoinRig.FIRST),
                RejoinRig.hidden(3, org.gregochr.home.sonos.device.NonRoom.Kind.INVISIBLE, RejoinRig.FIRST))));

            rig.run(2);
            assertThat(rig.writes()).isEmpty();

            rig.run(1);
            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void theSameHouseholdReadAgainDoesNotStartTheThreeSecondsAgain() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.run(2);
            rig.publish(rig.paired());

            rig.run(1);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void aPairThatReFormsTwiceIsStartedEachTime() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.run(5);
            assertThat(rig.loads()).containsExactly(RELAY_LOAD);

            rig.publish(rig.apart());
            rig.rendering(RejoinRig.SECOND, 20, false);
            rig.play();
            rig.relay.reportsBack(RejoinRig.SECOND);
            rig.state(RejoinRig.SECOND, TransportState.PLAYING, rig.relay.relayUri());
            rig.run(2);
            rig.relay.rig.sonos.clearCalls();
            rig.rejoin();
            rig.relay.rig.sonos.loadedOf(RejoinRig.FIRST, null, null);
            rig.relay.rig.sonos.transportOf(RejoinRig.FIRST, TransportState.STOPPED);
            rig.run(5);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }
    @Test
    void aTopologyReadBeforeTheLastOneIsNotTakenAsNews() throws Exception {
        try (RejoinRig rig = new RejoinRig(); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            var stale = rig.paired();
            rig.publish(rig.apart());
            rig.connectionEnds();
            rig.publish(stale);

            rig.run(70);

            // No claim was made at all: a claim would have started the room, or said why not.
            assertThat(rig.writes()).isEmpty();
            assertThat(log.messages()).noneMatch(line -> line.startsWith("A speaker rejoined"));
        }
    }

    @Test
    void aPlayIsNoLongerTheLastWordOnceAnotherCommandIsAccepted() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            var player = RejoinRig.id(RejoinRig.SECOND);
            var counts = rig.relay.counts;
            counts.acceptedPlay(java.util.List.of(player), RelayRig.ALIAS);

            assertThat(counts.playNumber(player, RelayRig.ALIAS)).isPresent();
            assertThat(counts.playNumber(player, "another")).isEmpty();
            long play = counts.playNumber(player, RelayRig.ALIAS).getAsLong();
            assertThat(counts.nothingSince(java.util.List.of(player), play)).isTrue();

            counts.accepted(java.util.List.of(player));

            assertThat(counts.playNumber(player, RelayRig.ALIAS)).isEmpty();
            assertThat(counts.nothingSince(java.util.List.of(player), play)).isFalse();
        }
    }
}
