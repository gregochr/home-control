package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.BACK;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.anHourOn;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.back;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.ends;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.givenBack;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.later;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.now;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.offline;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.online;
import static org.gregochr.home.sonos.command.RelayOutOfReachRig.room;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A speaker out of reach comes back: it gets its music back (docs/STEP-11.md 3.5, the owner's limits). */
class RelayOutOfReachTest {

    @ParameterizedTest
    @ValueSource(strings = {"offline first", "write stuck first"})
    void aSpeakerGoneThreeMinutesThatComesBackStoppedGetsItsMusicBackOnce(String order) throws Exception {
        try (RelayRig relay = anHourOn()) {
            if ("offline first".equals(order)) {
                offline(relay);
                ends(relay, EndReason.WRITE_STUCK);
            } else {
                ends(relay, EndReason.WRITE_STUCK);
                now(relay);
                offline(relay);
            }
            later(relay, 180);
            assertThat(relay.loads()).isEmpty();

            back(relay, TransportState.STOPPED);
            relay.stations.get(0).connected = true;
            later(relay, 60);
            relay.reportsBack(1);
            later(relay, 600);

            assertThat(givenBack(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aSpeakerThatPlayedItsOwnAddressAndComesBackStoppedGetsItsMusicBack() throws Exception {
        try (RelayRig relay = new RelayRig(org.gregochr.home.sonos.testing.SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();

            offline(relay);
            later(relay, 180);
            online(relay);
            relay.shows(1, TransportState.STOPPED, RelayRig.URI);
            later(relay, 30);

            assertThat(givenBack(relay)).containsExactly(BACK);
        }
    }

    @Test
    void pastTenMinutesItStaysQuiet() throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            ends(relay, EndReason.WRITE_STUCK);
            later(relay, 660);

            back(relay, TransportState.STOPPED);
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aPausePressedWhileItIsGoneWinsThoughItIsRefused() throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            ends(relay, EndReason.WRITE_STUCK);
            ThrowingCallable pause = () -> relay.commands.transport(RelayDebtRulesTest.key(relay, 1),
                TransportSpec.Action.PAUSE, "test");
            org.assertj.core.api.Assertions.assertThatThrownBy(pause).isInstanceOf(CommandRejectedException.class);
            later(relay, 60);

            back(relay, TransportState.STOPPED);
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aStopInTheAppBeforeItWasLostLeavesItQuiet() throws Exception {
        try (RelayRig relay = anHourOn()) {
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            offline(relay);
            later(relay, 60);

            back(relay, TransportState.STOPPED);
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void backAndPlayingWithAListenerItIsLoadedNothing() throws Exception {
        try (RelayRig relay = anHourOn()) {
            // Deaf to us and sounding all along: the listener it had is still served.
            relay.stations.get(0).oldListener = true;
            offline(relay);
            later(relay, 180);

            back(relay, TransportState.PLAYING);
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
            assertThat(room(relay).owed).isNull();
        }
    }

    @Test
    void aStopInTheAppOnceItHasPlayedAgainIsAPersons() throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            back(relay, TransportState.PLAYING);
            later(relay, 60);

            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
        }
    }

    @Test
    void aListenerDroppedForTakingNothingThenAStopIsNobodysStopThoughItNeverWentOffline() throws Exception {
        try (RelayRig relay = anHourOn()) {
            ends(relay, EndReason.WRITE_STUCK);

            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            assertThat(relay.counts.silent(RelayScript.player(1))).isFalse();
            later(relay, 30);

            assertThat(givenBack(relay)).containsExactly(BACK);
        }
    }

    @Test
    void aListenerTheSpeakerClosedThenAStopIsAPersons() throws Exception {
        try (RelayRig relay = anHourOn()) {
            ends(relay, EndReason.CLIENT_CLOSED);

            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.counts.silent(RelayScript.player(1))).isTrue();
        }
    }

    @Test
    void backPlayingWithAHalfOpenListenerThatThenEndsItIsCollectedOnce() throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            // Written to during the spell, into its buffer, and nothing since.
            later(relay, 60);
            relay.stations.get(0).lastTook = relay.rig.time.ticker().getAsLong();
            later(relay, 120);

            back(relay, TransportState.PLAYING);
            ends(relay, EndReason.WRITE_STUCK);
            // Not to be moved to the relay again within this test: that is a load of its own.
            room(relay).leftOff(relay.stations.get(0));
            later(relay, 16);
            // The load is heard, on the station's own address, and the speaker's network is well again.
            relay.stations.get(0).connected = true;
            relay.reportsBack(1);
            later(relay, 120);

            assertThat(givenBack(relay)).containsExactly(BACK);
        }
    }

    @Test
    void backPlayingWithItsOldListenerGoneAndANewOneWithinTenSecondsItIsLoadedNothing() throws Exception {
        try (RelayRig relay = anHourOn()) {
            offline(relay);
            ends(relay, EndReason.WRITE_STUCK);
            later(relay, 180);

            back(relay, TransportState.PLAYING);
            later(relay, 4);
            relay.stations.get(0).connected = true;
            later(relay, 120);

            assertThat(relay.loads()).isEmpty();
            assertThat(room(relay).owed).isNull();
        }
    }
}
