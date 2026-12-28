package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

/** What the fallbacks ask to have reloaded, and what they keep owing (docs/STEP-11.md 3.5). */
class RelayFallbackDecisionTest {

    private static final Set<TransportState> STOPPED = Set.of(TransportState.STOPPED);
    private static final Set<TransportState> TRIED =
        Set.of(TransportState.PLAYING, TransportState.TRANSITIONING, TransportState.STOPPED);

    private static FakeStation learned(RelayScript script, String track) {
        StationAddress address = TrackAddress.of(track).orElseThrow();
        relayStation(script, address);
        return script.relay.stations.get(script.relay.stations.size() - 1);
    }

    private static void relayStation(RelayScript script, StationAddress address) {
        script.relay.directory.judged(StationIds.of(RelayRig.id(), null),
            script.relay.directory.learn(RelayRig.id(), RelayRig.URI, address), Verdict.SUITABLE);
    }

    private static RelayRoom owing(RelayScript script, String media, TransportState transport) {
        RelayRoom room = script.room(1);
        room.media = media;
        room.transport = transport;
        room.owed = new RelayRoom.Owed(RelayKeys.listed(), () -> true, 0,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));
        return room;
    }

    @Test
    void aDebtSomeoneHasOvertakenIsDroppedAndTheRoomIsStillWatched() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = owing(script, script.relay.relayUri(), TransportState.PLAYING);
            room.owed = new RelayRoom.Owed(RelayKeys.listed(), () -> false, 0,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(room.owed).isNull();
            assertThat(script.sent).singleElement().satisfies(spec -> assertThat(spec.move().resume()).isFalse());
        }
    }

    @Test
    void aCommandThatArrivesWhileAnOwedRoomIsSentToKeepsThatTickFromSendingAgain() {
        try (RelayScript script = new RelayScript(1)) {
            owing(script, script.relay.relayUri(), TransportState.PLAYING);
            script.then = spec -> {
                script.relay.counts.accepted(Set.of(RelayScript.player(1)));
                spec.done().accept(ReloadSpec.Result.SKIPPED);
            };

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).hasSize(1);
        }
    }

    @Test
    void aCommandThatArrivesDuringTheLastSilentReloadKeepsThatTickFromSendingAgain() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = owing(script, script.relay.relayUri(), TransportState.STOPPED);
            room.owed = new RelayRoom.Owed(RelayKeys.listed(), () -> true, RelayFallbacks.OWED_TRIES,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));
            script.then = spec -> {
                script.relay.counts.accepted(Set.of(RelayScript.player(1)));
                spec.done().accept(ReloadSpec.Result.SKIPPED);
            };

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).singleElement().satisfies(spec -> {
                assertThat(spec.move().from()).isEqualTo(STOPPED);
                assertThat(spec.move().playIn()).isEmpty();
                assertThat(spec.move().resume()).isFalse();
            });
            assertThat(room.owed).isNull();
        }
    }

    @ParameterizedTest
    @CsvSource({"SENT, false", "MOVED_ON, true", "FAILED, true", "SKIPPED, true", "FELL_BACK, true",
        "OWED, true", "RAMP, true"})
    void aDebtIsPaidOnlyWhenTheRoomWasSentItsMusicOrHasMovedOn(ReloadSpec.Result result, boolean stillOwed) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = owing(script, RelayRig.URI, TransportState.STOPPED);
            script.answer(result);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(room.owed == null).isNotEqualTo(stillOwed);
            if (stillOwed) {
                assertThat(room.owed.tries()).isEqualTo(1);
            }
        }
    }

    @Test
    void anOwedRoomIsStartedOnlyFromStoppedUnlessItIsStillHeardOnAFailedStation() {
        try (RelayScript script = new RelayScript(1)) {
            learned(script, RelayRig.TRACK).silence = Duration.ofMinutes(1);
            owing(script, RelayRig.URI, TransportState.STOPPED);

            script.fallbacks.watch(RelayScript.player(1));
            owing(script, script.relay.relayUri(), TransportState.PLAYING);
            script.room(1).release();
            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).extracting(spec -> spec.move().from()).containsExactly(STOPPED, TRIED);
        }
    }

    @Test
    void givingUpOnARoomHeardPlayingItsOwnStationLeavesItWatchedAsBefore() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = owing(script, RelayRig.URI, TransportState.PLAYING);
            room.owed = new RelayRoom.Owed(RelayKeys.listed(), () -> true, RelayFallbacks.OWED_TRIES,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(room.owed).isNull();
            assertThat(room.leftOver).isFalse();
            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void givingUpOnARoomHeardOnAFailedStationSendsItNothingNotEvenInTheSameTick() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = owing(script, script.relay.relayUri(), TransportState.PLAYING);
            room.owed = new RelayRoom.Owed(RelayKeys.listed(), () -> true, RelayFallbacks.OWED_TRIES,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).isEmpty();
            assertThat(room.leftOver).isTrue();
            assertThat(room.recoveries).isEqualTo(RelayHandBack.ATTEMPTS);
        }
    }

    @Test
    void aStationGivenForAnotherFavouriteSaysNothingAboutThisOne() {
        try (RelayScript script = new RelayScript(1)) {
            learned(script, RelayRig.TRACK);
            FakeStation other = new FakeStation(TrackAddress.of(RelayRig.OTHER_TRACK).orElseThrow());
            other.verdict = Verdict.UNSUITABLE;
            RelayRoom room = script.room(1);
            room.media = script.relay.relayUri();
            room.transport = TransportState.PLAYING;
            room.give(RelayKeys.other(), other);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"unsuitable", "silent"})
    void theFaultOfAReplacedStationIsNotHeldAgainstTheOneThatReplacedIt(String fault) {
        try (RelayScript script = new RelayScript(1)) {
            FakeStation old = learned(script, RelayRig.TRACK);
            learned(script, RelayRig.OTHER_TRACK);
            // The room's speaker is still on the old one.
            old.listening(true);
            if ("silent".equals(fault)) {
                old.silence = Duration.ofMinutes(1);
            } else {
                old.verdict = Verdict.UNSUITABLE;
            }
            RelayRoom room = script.room(1);
            room.media = script.relay.relayUri();
            room.transport = TransportState.PLAYING;
            room.give(RelayKeys.listed(), old);

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).hasSize(1);
            assertThat(script.relay.directory.offer(RelayRig.id())).isPresent();
        }
    }

    private static RelayRoom.Check due(RelayScript script, FakeStation station) {
        script.relay.plays.check(RelayScript.player(1), RelayKeys.listed(), station, 0L,
            script.relay.counts.unchanged(RelayScript.player(1)));
        script.relay.advance(RelayPlays.CONNECT_WITHIN.plusSeconds(1));
        return script.room(1).check;
    }

    @Test
    void aMissIsCountedOnceForACheckHoweverOftenItIsTried() {
        try (RelayScript script = new RelayScript(1)) {
            FakeStation station = learned(script, RelayRig.TRACK);
            station.connected = false;
            due(script, station);
            script.accepts = false;

            for (int tick = 0; tick < 4; tick++) {
                script.fallbacks.checkConnections();
                script.relay.advance(RelayRoom.LONGEST_WAIT);
            }

            assertThat(script.relay.directory.status()).isNotEqualTo("unreachable");
        }
    }

    @Test
    void aCheckForARoomThatNoLongerLeadsItsGroupIsDroppedWithoutASend() {
        try (RelayScript script = new RelayScript(1, 2)) {
            FakeStation station = learned(script, RelayRig.TRACK);
            station.connected = false;
            due(script, station);
            script.relay.rig.sonos.publish(Topologies.grouped(2, 2, 1));

            script.fallbacks.checkConnections();

            assertThat(script.sent).isEmpty();
            assertThat(script.room(1).check).isNull();
        }
    }

    @ParameterizedTest
    @EnumSource(value = ReloadSpec.Result.class, names = {"SENT", "MOVED_ON", "FAILED", "SKIPPED"})
    void aCheckEndsOnceTheRoomWasSentBackEvenWhenACommandCameBeforeIt(ReloadSpec.Result result) {
        try (RelayScript script = new RelayScript(1)) {
            FakeStation station = learned(script, RelayRig.TRACK);
            station.connected = false;
            due(script, station);
            script.relay.counts.accepted(Set.of(RelayScript.player(1)));
            script.answer(result);

            script.fallbacks.checkConnections();

            assertThat(script.sent).hasSize(1);
            boolean over = result == ReloadSpec.Result.SENT || result == ReloadSpec.Result.MOVED_ON;
            assertThat(script.room(1).check == null).isEqualTo(over);
        }
    }

    @Test
    void aStoppedRoomWhoseStationCanStillServeItIsLeftAlone() {
        try (RelayScript script = new RelayScript(1)) {
            learned(script, RelayRig.TRACK);
            RelayRoom room = script.room(1);
            room.media = script.relay.relayUri();
            room.transport = TransportState.STOPPED;

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void aRoomIsNotJudgedBeforeItsStateIsKnownOrWhileItWaits(boolean stateUnknown) {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.media = script.relay.relayUri();
            room.transport = stateUnknown ? null : TransportState.PLAYING;
            if (!stateUnknown) {
                room.claim();
            }

            script.fallbacks.watch(RelayScript.player(1));

            assertThat(script.sent).isEmpty();
        }
    }
}
