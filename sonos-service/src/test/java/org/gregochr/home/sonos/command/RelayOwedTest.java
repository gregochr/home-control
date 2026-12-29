package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** A load is two calls, and either can fail: the room is never left quiet by it (docs/STEP-11.md 3.5). */
class RelayOwedTest {

    private static final String BACK = "load(1,own,play)";
    private static final String PLAY = "play(1)";

    /** A room on the relay whose station has gone quiet, so that the next tick reloads it. */
    private static RelayRig quiet() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.stations.get(0).silence = Duration.ofSeconds(10);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static CallResult.Failure<?> timedOut(Step step) {
        return new CallResult.TimedOut<>(step);
    }

    private static List<String> sends(RelayRig relay) {
        return relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.equals(PLAY) || call.startsWith("clear(")).toList();
    }

    private static void assertPlayingItsStation(RelayRig relay) {
        assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
    }

    @Test
    void aPlayThatFailsAfterTheAddressWasSetIsTriedOnceMore() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));

            relay.tick();

            assertThat(sends(relay)).containsExactly(BACK, PLAY, PLAY);
            assertPlayingItsStation(relay);
            assertThat(relay.reloads().get(0).outcome()).isInstanceOf(Outcome.Succeeded.class);
        }
    }

    @Test
    void aPlayThatTimedOutButWorkedIsFoundByReadingAndNotSentAgain() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failAfterApplying(Step.PLAY, 1, timedOut(Step.PLAY));

            relay.tick();

            assertThat(sends(relay)).containsExactly(BACK, PLAY);
            assertThat(relay.reloads().get(0).outcome()).isInstanceOf(Outcome.Succeeded.class);
        }
    }

    @Test
    void anAddressSetThatTimedOutButWorkedIsStillPlayed() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failAfterApplying(Step.SET_URI, 1, timedOut(Step.SET_URI));

            relay.tick();

            assertThat(sends(relay)).containsExactly(BACK, PLAY);
            assertPlayingItsStation(relay);
        }
    }

    @Test
    void anAddressThatNeverReachedThePlayerSendsNothingMore() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failNext(Step.SET_URI, 1, timedOut(Step.SET_URI));

            relay.tick();

            assertThat(sends(relay)).containsExactly(BACK);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(relay.relayUri());
            assertThat(relay.reloads().get(0).outcome()).isInstanceOf(Outcome.Failed.class);
        }
    }

    @Test
    void aMoveToTheRelayWhosePlayKeepsFailingLoadsTheStationAgainAtOnce() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));

            relay.tick();

            assertThat(sends(relay)).containsExactly("load(1,relay,play)", PLAY, PLAY, BACK, PLAY);
            assertPlayingItsStation(relay);
        }
    }

    /** A room every Play fails for, then healed: it is stopped, on its station, and owed. */
    private static RelayRig owed() throws Exception {
        RelayRig relay = quiet();
        relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
        relay.tick();
        assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.STOPPED);
        relay.rig.sonos.healAll();
        relay.rig.sonos.clearCalls();
        return relay;
    }

    @Test
    void aRoomLeftStoppedIsStartedAgainFiveSecondsLaterAndNotBefore() throws Exception {
        try (RelayRig relay = owed()) {
            relay.advance(Duration.ofSeconds(5).minusNanos(1));
            relay.tick();
            assertThat(sends(relay)).isEmpty();

            relay.advance(Duration.ofNanos(1));
            relay.tick();

            assertThat(sends(relay)).containsExactly(BACK, PLAY);
            assertPlayingItsStation(relay);
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofMinutes(2));
            relay.tick();
            assertThat(sends(relay)).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"commanded", "other media", "paused", "playing"})
    void aRoomOwedItsMusicIsNotStartedOnceSomeoneHasStoppedOrChangedIt(String what) throws Exception {
        try (RelayRig relay = owed()) {
            switch (what) {
                case "commanded" -> relay.commands.transport("room_1", TransportSpec.Action.PAUSE, "test");
                case "other media" -> relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);
                case "paused" -> relay.rig.sonos.transportOf(1, TransportState.PAUSED);
                default -> relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            }
            relay.settle();
            relay.rig.sonos.clearCalls();

            for (int i = 0; i < 4; i++) {
                relay.advance(Duration.ofSeconds(61));
                relay.tick();
            }

            assertThat(sends(relay)).isEmpty();
            // Given up at once, not tried five times over and then warned about.
            assertThat(relay.plays.rooms().of(FakeIds.player(1)).owed).isNull();
        }
    }

    @Test
    void afterFiveTriesTheRoomIsGivenUpWithOneWarning() throws Exception {
        try (RelayRig relay = quiet(); LogCapture log = new LogCapture(RelayCollector.class)) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.tick();
            relay.reportsBack(1);
            relay.rig.sonos.clearCalls();

            for (int i = 0; i < 12; i++) {
                relay.advance(Duration.ofSeconds(61));
                relay.tick();
            }

            assertThat(sends(relay).stream().filter(BACK::equals)).hasSize(RelayCollector.OWED_TRIES);
            assertThat(log.messages()).containsExactly(
                "A room the relay left stopped could not be started again after 5 tries");
        }
    }

    @Test
    void shutdownStartsARoomThatIsStillOwed() throws Exception {
        try (RelayRig relay = owed()) {
            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertPlayingItsStation(relay);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aMoveWhoseEveryCallFailsIsStillOwed(boolean tickedWhileTheStartRuns) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.tick();
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();

            relay.advance(Duration.ofSeconds(5));
            if (tickedWhileTheStartRuns) {
                var start = relay.rig.sonos.hold(Step.PLAY, 1);
                relay.supervisor.tick();
                start.awaitEntered();
                relay.supervisor.tick();
                start.release();
                relay.settle();
            } else {
                relay.tick();
            }
            // Whichever came first, the start or the tick's look at the room, it is not moved again.
            relay.tick();

            assertThat(sends(relay)).containsExactly(BACK, PLAY);
            assertPlayingItsStation(relay);
        }
    }

    @Test
    void aRoomThatCannotBeReadAfterAFailedPlayIsOwedRatherThanForgotten() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
            var read = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.supervisor.tick();
            read.awaitEntered();
            relay.rig.sonos.failNext(Step.TRANSPORT_INFO, 1, timedOut(Step.TRANSPORT_INFO));
            read.release();
            relay.settle();
            relay.rig.sonos.healAll();
            relay.rig.sonos.clearCalls();

            relay.advance(Duration.ofSeconds(5));
            relay.tick();

            assertPlayingItsStation(relay);
        }
    }
}
