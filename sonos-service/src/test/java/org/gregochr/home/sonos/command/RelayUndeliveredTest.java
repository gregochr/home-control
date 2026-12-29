package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RelayDebtRulesTest.key;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/**
 * A load that certainly never reached the speaker (the connection was never made, or it was refused) is no load at all
 * (docs/STEP-11.md 3.5).
 */
class RelayUndeliveredTest {

    private static final CallResult.Unreachable<Void> NEVER_SENT =
        new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.SET_URI);
    private static final CallResult.TimedOut<Void> LOST = new CallResult.TimedOut<>(Step.PLAY);
    private static final String BACK = "load(1,own,play)";

    private static RelayRoom room(RelayRig relay) {
        return relay.plays.rooms().of(RelayScript.player(1));
    }

    /** A room on the relay, heard there. */
    private static RelayRig relayed() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.tick();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    /** A room on the relay whose station has gone quiet, so that the next tick brings it back to its own address. */
    private static RelayRig quiet() throws Exception {
        RelayRig relay = relayed();
        relay.stations.get(0).silence = Duration.ofSeconds(10);
        // A station that has gone silent sends nobody anything.
        relay.stations.get(0).taking = false;
        return relay;
    }

    /** A room left stopped on its station's address and owed, every Play having failed. */
    private static RelayRig owed() throws Exception {
        RelayRig relay = quiet();
        relay.rig.sonos.failAlways(Step.PLAY, 1, LOST);
        relay.tick();
        relay.rig.sonos.healAll();
        assertThat(room(relay).owed).isNotNull();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static void play(RelayRig relay) throws Exception {
        relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
        relay.settle();
    }

    /** The next favourite play fails so, having run {@code meanwhile}; returns what was owed while it was out. */
    private static AtomicReference<RelayRoom.Owed> undelivered(RelayRig relay, Runnable meanwhile) {
        AtomicReference<RelayRoom.Owed> during = new AtomicReference<>();
        relay.rig.sonos.favouritePlayIs(new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.SET_URI));
        relay.rig.sonos.onCompoundPlay(deadlines -> {
            during.set(room(relay).owed);
            meanwhile.run();
        });
        return during;
    }

    @Test
    void aPersonsPlayThatNeverReachedTheSpeakerMakesNoDebtOfItsOwn() throws Exception {
        try (RelayRig relay = relayed()) {
            assertThat(room(relay).owed).isNull();
            AtomicReference<RelayRoom.Owed> during = undelivered(relay, () -> { });

            play(relay);

            // Armed at the send, and taken back once the call is known never to have left.
            assertThat(during.get()).isNotNull();
            assertThat(room(relay).owed).isNull();
        }
    }

    @Test
    void aPlayThatNeverReachedTheSpeakerLeavesTheDebtThatWasOpenWithItsAgeAndTries() throws Exception {
        try (RelayRig relay = RelayDebtRulesTest.owed(false)) {
            RelayRoom.Owed before = room(relay).owed;
            relay.advance(Duration.ofSeconds(61));
            AtomicReference<RelayRoom.Owed> during = undelivered(relay, () -> { });

            play(relay);

            assertThat(during.get().cause()).isNotEqualTo(before.cause());
            assertThat(room(relay).owed.cause()).isEqualTo(before.cause());
            assertThat(room(relay).owed.tries()).isEqualTo(before.tries());
        }
    }

    @Test
    void aPauseThatArrivesWhileSuchAPlayIsStillOutWinsAndTheOldDebtIsNotPutBack() throws Exception {
        try (RelayRig relay = RelayDebtRulesTest.owed(false)) {
            relay.advance(Duration.ofSeconds(61));
            AtomicReference<RelayRoom.Owed> during = undelivered(relay,
                () -> relay.commands.transport(key(relay, 1), TransportSpec.Action.PAUSE, "test"));

            play(relay);
            // The pause, queued behind the play, has run by now.
            relay.settle();
            relay.tick();

            assertThat(during.get()).isNotNull();
            assertThat(room(relay).owed).isNull();
        }
    }

    @Test
    void theWayBackThatNeverReachesTheSpeakerIsOwedFromTheFirstSendAndTriedOnTheBackOffCountingNoTry()
            throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failAlways(Step.SET_URI, 1, NEVER_SENT);
            relay.tick();
            RelayRoom.Owed first = room(relay).owed;
            assertThat(first).isNotNull();

            // Within the 5 minutes the silent station rests: past them the room may be moved again as well.
            for (int tick = 0; tick < 3; tick++) {
                relay.advance(Duration.ofSeconds(61));
                relay.tick();
            }

            assertThat(room(relay).owed.cause().made()).isEqualTo(first.cause().made());
            assertThat(room(relay).owed.tries()).isZero();
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(61));
            relay.tick();
            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void theWayBackThatNeverReachesTheSpeakerIsGivenUpAfterTenMinutes() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failAlways(Step.SET_URI, 1, NEVER_SENT);
            relay.tick();
            // Or a station still silent would start a fresh recovery once this one is over.
            relay.stations.get(0).silence = Duration.ZERO;

            for (int minute = 0; minute < 11; minute++) {
                relay.advance(Duration.ofSeconds(61));
                relay.tick();
            }
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(61));
            relay.tick();

            assertThat(room(relay).owed).isNull();
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aMoveOfAPlayingRoomThatNeverReachesTheSpeakerOwesNothingAndIsTriedAgain() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failNext(Step.SET_URI, 1, NEVER_SENT);

            relay.tick();

            assertThat(room(relay).owed).isNull();
            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
            relay.advance(Duration.ofSeconds(61));
            relay.tick();
            relay.tick();
            assertThat(relay.loads()).containsExactly("load(1,relay,play)", "load(1,relay,play)");
        }
    }
}
