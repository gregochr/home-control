package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** What the record of a room, its stamps and its reloads hold after each thing that happens. */
class RelayRecordDecisionTest {

    private static final PlayerId ONE = RelayScript.player(1);

    private static boolean waitsOnlyTheShortest(RelayScript script, RelayRoom room) {
        room.failed(() -> true);
        script.relay.advance(RelayRoom.FIRST_WAIT.plusMillis(1));
        return !room.backingOff();
    }

    private static void send(RelayScript script, ReloadSpec.Move move) {
        script.reloads.send(ONE, script.reloads.target(RelayRig.id()).orElseThrow(), move, () -> true,
            result -> { });
    }

    private static ReloadSpec.Move nothing() {
        return ReloadSpec.Move.toStation(Set.of(), Set.of());
    }

    @Test
    void aNewPlayStartsTheBackOffAgainFromTheShortest() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.failed(() -> true);
            room.failed(() -> true);

            room.played(null);

            assertThat(waitsOnlyTheShortest(script, room)).isTrue();
        }
    }

    @Test
    void aCommandThatEndsAWaitStartsTheBackOffAgainFromTheShortest() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.failed(() -> false);
            room.failed(() -> false);

            assertThat(room.backingOff()).isFalse();
            assertThat(waitsOnlyTheShortest(script, room)).isTrue();
        }
    }

    @Test
    void reloadsSentWhileTheRoomIsDirectDoNotStretchThatHour() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            for (int n = 0; n < RelayRoom.RELOADS_MOST; n++) {
                room.reloaded();
            }
            script.relay.advance(Duration.ofMinutes(10));
            room.reloaded();
            script.relay.advance(Duration.ofMinutes(50).plusSeconds(1));

            assertThat(room.direct()).isFalse();
        }
    }

    @Test
    void onlyTheDebtThatWasReadIsReplaced() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            var newer = new RelayRoom.Owed(RelayKeys.listed(), () -> true, 0,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));
            room.owed = newer;

            room.swapOwed(new RelayRoom.Owed(RelayKeys.other(), () -> true, 0,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0)), null);

            assertThat(room.owed).isSameAs(newer);
        }
    }

    @Test
    void whereTheRoomIsIsNotedOnlyForAPlayThisServiceKnows() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.onRelay(true);
            assertThat(room.intent).isNull();
            room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, false);

            room.onRelay(true);

            assertThat(room.intent.relayed()).isTrue();
        }
    }

    @Test
    void aRoomIsCommandedOnlyOnceACommandNamesIt() {
        try (RelayScript script = new RelayScript(1)) {
            assertThat(script.relay.counts.uncommanded(ONE)).isTrue();

            script.relay.counts.accepted(Set.of(ONE));

            assertThat(script.relay.counts.uncommanded(ONE)).isFalse();
            assertThat(script.relay.counts.unchangedSincePlay(ONE).getAsBoolean())
                .as("with no play accepted, counted from now").isTrue();
        }
    }

    @Test
    void theOfferIsMadeOnlyWhileTheGateIsOpenAndTheRoomMayMove() throws Exception {
        try (RelayScript script = new RelayScript(1, 2)) {
            script.relay.moved(1);
            RelayPlays plays = script.relay.plays;
            assertThat(plays.offer(RelayRig.id(), ONE)).isPresent();
            script.room(1).reloaded();
            script.room(1).reloaded();
            assertThat(plays.offer(RelayRig.id(), ONE)).as("no room for the way back").isEmpty();

            plays.close(Duration.ZERO);

            assertThat(plays.offer(RelayRig.id(), RelayScript.player(2))).isEmpty();
        }
    }

    @Test
    void aPlayThroughTheRelayIsNotedAndOneThatFellBackIsNot() {
        try (RelayScript script = new RelayScript(1)) {
            FakeStation station = new FakeStation(TrackAddress.of(RelayRig.TRACK).orElseThrow());
            var offer = new RelayHook.Offer(null, station, 0L);

            script.relay.plays.played(ONE, script.relay.spec(), FavouritePlay.played(RelayRig.URI), offer);
            assertThat(script.room(1).given).isNull();
            assertThat(script.room(1).check).isNull();

            var taken = RelayRig.favourites(RelayRig.URI).get(0);
            script.relay.plays.played(ONE, script.relay.spec(),
                new FavouritePlay(FavouritePlay.Kind.PLAYED, RelayRig.URI, taken, false), offer);

            assertThat(script.room(1).given.station()).isSameAs(station);
            assertThat(script.room(1).check).isNotNull();
            assertThat(script.relay.directory.copyHeld(RelayKeys.listed())).isPresent();
        }
    }

    @Test
    void aMoveThatReachedTheRelayIsNotedOnTheRecord() {
        try (RelayScript script = new RelayScript(1)) {
            script.room(1).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
            FakeStation station = new FakeStation(TrackAddress.of(RelayRig.TRACK).orElseThrow());

            script.relay.plays.movedToRelay(ONE, RelayKeys.listed(), station);

            assertThat(script.room(1).intent.relayed()).isTrue();
            assertThat(script.room(1).given.station()).isSameAs(station);
        }
    }

    @Test
    void aReloadThatIsQueuedClaimsTheRoomAndOneForARoomNotListedBacksOff() {
        try (RelayScript script = new RelayScript(1)) {
            send(script, nothing());
            assertThat(script.room(1).busy()).isTrue();

            script.reloads.send(RelayScript.player(9), script.reloads.stationTarget(RelayKeys.listed()), nothing(),
                () -> true, result -> { });

            assertThat(script.room(9).backingOff()).isTrue();
        }
    }

    @Test
    void aReloadThatWasSentClearsTheBackOffAndPaysTheDebt() {
        try (RelayScript script = new RelayScript(1)) {
            RelayRoom room = script.room(1);
            room.failed(() -> true);
            room.failed(() -> true);
            room.owed = new RelayRoom.Owed(RelayKeys.listed(), () -> true, 0,
                new RelayRoom.Standing(null, Set.of(), Set.of(), null, false, false, null, 0));
            script.answer(ReloadSpec.Result.SENT);

            send(script, nothing());

            assertThat(room.owed).isNull();
            assertThat(room.backingOff()).isFalse();
            assertThat(waitsOnlyTheShortest(script, room)).isTrue();
        }
    }

    @ParameterizedTest
    @CsvSource({"true, x-rincon-mp3radio:relay", "false, x-sonosapi-stream:s1?sid=254"})
    void whatWasSentIsWhatTheRoomIsTakenToHold(boolean relayed, String media) {
        try (RelayScript script = new RelayScript(1)) {
            script.room(1).intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, relayed, true);
            script.answer(ReloadSpec.Result.SENT);

            send(script, relayed ? ReloadSpec.Move.toRelay(media, Set.of()) : nothing());

            assertThat(script.room(1).media).isEqualTo(media);
            assertThat(script.room(1).intent.relayed()).isEqualTo(relayed);
        }
    }

    @Test
    void aRoomSentNothingToLoadHoldsNothing() {
        try (RelayScript script = new RelayScript(1)) {
            script.relay.rig.states.favouritesLoaded(List.of());
            script.answer(ReloadSpec.Result.SENT);

            script.reloads.send(ONE, script.reloads.stationTarget(RelayKeys.listed()), nothing(), () -> true,
                result -> { });

            assertThat(script.room(1).media).isEmpty();
        }
    }

    @Test
    void startingARoomThatWasOwedDoesNotCountTowardsTheReloadLimit() {
        try (RelayScript script = new RelayScript(1)) {
            script.answer(ReloadSpec.Result.SENT);
            for (int n = 0; n < RelayRoom.RELOADS_MOST; n++) {
                send(script, new ReloadSpec.Move(null, Set.of(), Set.of(), true));
            }

            assertThat(script.room(1).mayMove()).isTrue();
        }
    }

    @Test
    void onlyAListedFavouriteWithAnAddressIsATarget() {
        try (RelayScript script = new RelayScript(1)) {
            assertThat(script.reloads.target("0123456789abcdef")).isEmpty();
            script.relay.rig.states.favouritesLoaded(RelayRig.favourites(null));

            assertThat(script.reloads.target(RelayRig.id())).isEmpty();
        }
    }

    @Test
    void aRampOnAnotherRoomThatDoesNotFollowOneOfThePlayersDoesNotCover() {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            RampView view = mock(RampView.class);
            var other = rig.room(2);

            assertThat(RampCover.covers(rig.states.catalogue(), Set.of(ONE),
                room -> room.equals(other) ? Optional.of(view) : Optional.empty(), room -> false)).isFalse();
        }
    }
}
