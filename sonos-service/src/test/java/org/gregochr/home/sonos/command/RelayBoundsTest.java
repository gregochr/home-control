package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** The exact bounds of the relay's waits and limits (docs/STEP-11.md 3.3, 3.5 and 5). */
class RelayBoundsTest {

    private static final Duration ONE_NANO = Duration.ofNanos(1);

    @Test
    void theDirectReadAndTheVerdictAreGivenTwoAndThirtySeconds() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);

            relay.tick();

            assertThat(relay.stations.get(0).verdictPatience()).isEqualTo(Duration.ofSeconds(30));
            assertThat(relay.rig.sonos.callsWithDeadlines().stream()
                .filter(call -> "playing(1)".equals(call.text())).map(FakeSonos.Call::deadline)
                .map(deadline -> deadline.remaining()).findFirst()).contains(Duration.ofSeconds(2));
        }
    }

    @Test
    void aPlayWaitsTwoSecondsForAudio() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);

            relay.rig.runQueued(1, relay.spec());

            assertThat(relay.stations.get(0).audioPatience()).isEqualTo(Duration.ofSeconds(2));
        }
    }

    @Test
    void theConnectionIsCheckedAtFiveSecondsAndNotBeforeAndTheMissIsWarnedOnceOnly() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2, 3));
                LogCapture log = new LogCapture(RelayPlays.class)) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            for (int room = 2; room <= 3; room++) {
                relay.rig.runQueued(room, relay.spec());
                relay.reportsBack(room);
            }
            relay.rig.sonos.clearCalls();

            relay.advance(Duration.ofSeconds(5).minus(ONE_NANO));
            relay.tick();
            assertThat(relay.loads()).isEmpty();
            assertThat(log.messages()).isEmpty();
            relay.advance(ONE_NANO);
            relay.tick();

            assertThat(relay.loads()).hasSize(3);
            assertThat(log.messages()).containsExactly(
                "No speaker can connect to the relay (is its port open in the firewall?): radio plays directly for "
                    + "an hour");
        }
    }

    @Test
    void theThirdReloadCountsOnlyWithinFifteenMinutesAndTheRoomIsDirectForExactlyAnHour() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            var room = FakeIds.player(1);
            relay.plays.rooms().of(room).reloaded();
            relay.plays.rooms().of(room).reloaded();
            relay.advance(Duration.ofMinutes(15));
            relay.plays.rooms().of(room).reloaded();
            relay.plays.rooms().of(room).reloaded();
            assertThat(relay.plays.rooms().of(room).direct()).isFalse();

            relay.plays.rooms().of(room).reloaded();

            assertThat(relay.plays.rooms().of(room).direct()).isTrue();
            relay.advance(Duration.ofHours(1).minus(ONE_NANO));
            assertThat(relay.plays.rooms().of(room).direct()).isTrue();
            relay.advance(ONE_NANO);
            assertThat(relay.plays.rooms().of(room).direct()).isFalse();
        }
    }

    @Test
    void theTwoReloadsBeforeTheThirdLeaveTheRoomOnTheRelay() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            var room = FakeIds.player(1);
            relay.plays.rooms().of(room).reloaded();
            relay.advance(Duration.ofMinutes(15).minus(ONE_NANO));
            relay.plays.rooms().of(room).reloaded();
            assertThat(relay.plays.rooms().of(room).direct()).isFalse();

            relay.plays.rooms().of(room).reloaded();

            assertThat(relay.plays.rooms().of(room).direct()).isTrue();
        }
    }

    @Test
    void aFailedReloadWaitsFiveThenTwiceAsLongAndARecoveryStopsAfterFiveTries() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            RelayEdgeTest.leftOver(relay, RelayRig.id());
            relay.rig.sonos.failAlways(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI, false));
            relay.tick();
            assertThat(relay.reloads()).hasSize(1);

            int tries = 1;
            for (int seconds : new int[] {5, 10, 20, 40}) {
                tries++;
                relay.advance(Duration.ofSeconds(seconds).minus(ONE_NANO));
                relay.tick();
                assertThat(relay.reloads()).hasSize(tries - 1);
                relay.advance(ONE_NANO);
                relay.tick();
                assertThat(relay.reloads()).hasSize(tries);
            }
            relay.advance(Duration.ofMinutes(1));
            relay.tick();

            assertThat(relay.reloads()).hasSize(5);
        }
    }

    @Test
    void aReadThatTaughtNothingIsMadeAgainAtThirtySecondsAndNotBefore() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.failNext(Step.TRANSPORT_INFO, 1, new CallResult.TimedOut<>(Step.TRANSPORT_INFO, false));
            relay.tick();

            relay.advance(Duration.ofSeconds(30).minus(ONE_NANO));
            relay.tick();
            assertThat(relay.stations).isEmpty();
            relay.advance(ONE_NANO);
            relay.tick();

            assertThat(relay.stations).hasSize(1);
        }
    }
}
