package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The less travelled ends of a failed reload, a check and the record of a room (docs/STEP-11.md 3.5). */
class RelayRecoveryTest {

    private static final PlayerId ONE = FakeIds.player(1);

    private static CallResult.Failure<?> timedOut(Step step) {
        return new CallResult.TimedOut<>(step);
    }

    private static RelayRig quiet() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        relay.stations.get(0).silence = Duration.ofSeconds(10);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    private static List<String> sends(RelayRig relay) {
        return relay.rig.sonos.calls().stream()
            .filter(call -> call.startsWith("load(") || call.startsWith("play(") || call.startsWith("clear("))
            .toList();
    }

    /** Runs the tick's reload, and lets something happen on the speaker while its Play is on the way. */
    private static void duringPlay(RelayRig relay, Runnable meanwhile) throws Exception {
        relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
        Gate play = relay.rig.sonos.hold(Step.PLAY, 1);
        relay.supervisor.tick();
        play.awaitEntered();
        meanwhile.run();
        play.release();
        relay.settle();
    }

    @ParameterizedTest
    @EnumSource(names = {"PAUSED", "TRANSITIONING"})
    void aRoomFoundNotStoppedAfterAFailedPlayIsNotSentAnother(TransportState found) throws Exception {
        try (RelayRig relay = quiet()) {
            duringPlay(relay, () -> relay.rig.sonos.transportOf(1, found));

            assertThat(sends(relay)).containsExactly("load(1,own,play)", "play(1)");
            // Paused is seen, and pays; opening is not yet its audio, so the debt waits.
            assertThat(relay.plays.rooms().of(ONE).owed == null).isEqualTo(found == TransportState.PAUSED);
        }
    }

    @Test
    void aRetryThatFailsButLeftTheRoomPlayingIsNotOwed() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.rig.sonos.failAfterApplying(Step.PLAY, 1, timedOut(Step.PLAY));

            relay.tick();
            // The speaker says what it does, as its event would.
            relay.reportsBack(1);

            assertThat(relay.plays.rooms().of(ONE).owed).isNull();
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aClearingThatFailsIsTriedAgain() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            RelayEdgeTest.leftOver(relay, "fedcba9876543210");
            relay.rig.sonos.failNext(Step.SET_URI, 1, timedOut(Step.SET_URI));
            relay.tick();
            relay.advance(Duration.ofSeconds(5));

            relay.tick();

            assertThat(sends(relay)).containsExactly("clear(1)", "clear(1)");
        }
    }

    @Test
    void aStoppedRoomWhoseStationAddressFailsToLoadIsNotPlayed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            relay.shows(1, TransportState.STOPPED, relay.relayUri());
            Current.unsuitable(relay.directory, RelayRig.id());
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failNext(Step.SET_URI, 1, timedOut(Step.SET_URI));

            relay.tick();

            assertThat(sends(relay)).containsExactly("load(1,own,keep)");
            assertThat(relay.plays.rooms().of(ONE).owed).isNull();
        }
    }

    @Test
    void anOwedRoomWhoseAddressStillCannotBeSetStaysOwed() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.tick();
            relay.rig.sonos.healAll();
            relay.rig.sonos.failNext(Step.SET_URI, 1, timedOut(Step.SET_URI));
            relay.rig.sonos.loadedOf(1, relay.relayUri(), null);
            relay.advance(Duration.ofSeconds(5));
            relay.tick();
            assertThat(relay.plays.rooms().of(ONE).owed).isNotNull();

            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void shutdownHandsBackARoomToldToBeSilentWithoutPlayingIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            Debts.owe(relay, ONE, RelayKeys.listed());
            Debts.silencing(relay.counts, ONE);
            relay.rig.sonos.clearCalls();

            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertThat(sends(relay)).containsExactly("load(1,own,keep)");
        }
    }

    @Test
    void aRoomThatJoinedAnotherGroupIsNeitherCheckedNorHandedBack() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(2);
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(5));

            relay.tick();
            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertThat(relay.plays.rooms().of(FakeIds.player(2)).check).isNull();
            assertThat(sends(relay)).isEmpty();
        }
    }

    @Test
    void aCheckWaitsOutTheBackingOffOfAFailedReload() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            relay.rig.sonos.clearCalls();
            relay.rig.sonos.failNext(Step.SET_URI, 1, timedOut(Step.SET_URI));
            relay.advance(Duration.ofSeconds(5));
            relay.tick();

            relay.tick();

            assertThat(sends(relay)).containsExactly("load(1,own,play)");
            assertThat(relay.plays.rooms().of(ONE).check).isNotNull();
        }
    }

    @Test
    void aCheckWhoseReloadLeavesTheRoomOwedKeepsBoth() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
            relay.advance(Duration.ofSeconds(5));

            relay.tick();

            assertThat(relay.plays.rooms().of(ONE).check).isNotNull();
            assertThat(relay.plays.rooms().of(ONE).owed).isNotNull();
        }
    }

    @Test
    void theRecordOfARoomKeepsWhatIsNewerAndForgetsAReloadThatNeverAnswers() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            var room = relay.plays.rooms().of(ONE);
            relay.moved(1);
            var check = room.check;
            room.swapCheck(null, null);
            assertThat(room.check).isSameAs(check);

            Debts.owe(relay, ONE, named("one"));
            room.owed = room.owed.tried();
            Debts.owe(relay, ONE, named("one"));
            assertThat(room.owed.tries()).isEqualTo(1);
            Debts.owe(relay, ONE, named("two"));
            assertThat(room.owed.tries()).isZero();
            // One that a command has since voided is replaced, so the new debt has its own stamp and tries.
            room.owed = Debts.debt(relay, named("two"), 3);
            Debts.silencing(relay.counts, ONE);
            Debts.owe(relay, ONE, named("two"));
            assertThat(room.owed.tries()).isZero();

            room.claim();
            relay.advance(RelayRoom.IN_FLIGHT.minusNanos(1));
            assertThat(room.busy()).isTrue();
            relay.advance(Duration.ofNanos(1));
            assertThat(room.busy()).isFalse();
        }
    }

    @Test
    void aMoveForARoomNeverPlayedHereIsNotRemembered() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.plays.movedToRelay(ONE, named("id"), new org.gregochr.home.sonos.testing.FakeStation(
                new StationAddress("https://stream.example.com/one")));

            assertThat(relay.plays.rooms().of(ONE).intent).isNull();
        }
    }

    @Test
    void shutdownStopsWaitingForASendThatDoesNotFinish() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            Thread closer = new Thread(() -> {
                try {
                    relay.plays.close(Duration.ofMillis(1));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            });

            relay.plays.send(ONE, RelayKeys.listed(), () -> {
                closer.start();
                try {
                    closer.join(Duration.ofSeconds(30));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
                return null;
            }, () -> null);

            assertThat(closer.isAlive()).isFalse();
            assertThat(relay.plays.closed()).isTrue();
        }
    }

    @Test
    void aReloadTheQueuesRefuseHoldsNothingBack() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            relay.rig.queues.shutdown(Duration.ofMillis(100));

            relay.supervisor.tick();

            assertThat(relay.plays.rooms().of(ONE).busy()).isFalse();
        }
    }

    @Test
    void withNoRelayNothingIsOfferedKeptOrHeldShut() {
        assertThat(RelayHook.NONE.offer("id", ONE)).isEmpty();
        assertThat(RelayHook.NONE.<String>send(ONE, named("id"), () -> "open", () -> "closed")).isEqualTo("open");
        RelayHook.NONE.took("id", "alias", null);
        Mark stamp = RelayHook.NONE.loading(ONE, "uri");
        RelayHook.NONE.found(ONE, TransportState.PLAYING, null);
        RelayHook.NONE.ended(ONE, true, false);
        RelayHook.NONE.begin(ONE, null);
        RelayHook.NONE.stamp(ONE);
        RelayHook.NONE.unstamp(ONE);
        assertThat(stamp).isEqualTo(new Mark(0, 0));
        assertThat(RelayHook.NONE.silent(ONE) || RelayHook.NONE.seenSince(ONE, stamp)).isFalse();
        assertThat(new RelayDirectory.Held("alias", RelayRig.radio("FV:2/1", "One", "u")))
            .hasToString("Held[alias=alias]");
    }

    @ParameterizedTest
    @ValueSource(strings = {"paused", "media", "unreadable"})
    void aLearningReadThatDoesNotMatchTeachesNothing(String why) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            switch (why) {
                case "paused" -> relay.rig.sonos.transportOf(1, TransportState.PAUSED);
                case "media" -> relay.rig.sonos.loadedOf(1, RelayRig.OTHER_URI, RelayRig.TRACK);
                default -> relay.rig.sonos.failNext(Step.TRANSPORT_INFO, 1, timedOut(Step.TRANSPORT_INFO));
            }

            relay.tick();

            assertThat(relay.stations).isEmpty();
        }
    }

    @Test
    void aStationLearnedAgainFromAnotherAddressIsANewOne() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            var first = relay.directory.learn("id", "uri", new StationAddress("https://stream.example.com/one"));
            Current.stale(relay.directory, "id");
            var moved = relay.directory.learn("id", "uri", new StationAddress("https://stream.example.com/two"));
            Current.stale(relay.directory, "id");
            var other = relay.directory.learn("id", "other", new StationAddress("https://stream.example.com/two"));

            assertThat(moved).isNotSameAs(first);
            assertThat(other).isNotSameAs(moved);
        }
    }

    /** Does something on the speaker as the nth Play reaches it. */
    private static void atPlay(RelayRig relay, int nth, Runnable action) {
        AtomicInteger plays = new AtomicInteger();
        relay.rig.sonos.onCall(call -> {
            if (call.startsWith("play(") && plays.incrementAndGet() == nth) {
                action.run();
            }
        });
    }

    private static void failPlays(RelayRig relay, int times) {
        for (int i = 0; i < times; i++) {
            relay.rig.sonos.failNext(Step.PLAY, 1, timedOut(Step.PLAY));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRetryThatFailsIsJudgedByWhatTheRoomIsThenPlaying(boolean ours) throws Exception {
        try (RelayRig relay = quiet()) {
            failPlays(relay, 2);
            atPlay(relay, 2, () -> {
                if (!ours) {
                    relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);
                }
                relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            });

            relay.tick();

            assertThat(sends(relay)).containsExactly("load(1,own,play)", "play(1)", "play(1)");
            // Playing its own it needs nothing; playing something else it is someone else's: reports are waited for,
            // and then it is owed nothing.
            relay.advance(Duration.ofSeconds(61));
            relay.tick();
            relay.advance(Duration.ofSeconds(61));
            relay.tick();
            assertThat(relay.plays.rooms().of(ONE).owed).isNull();
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(ours ? RelayRig.URI : "x-rincon-queue:1");
        }
    }

    @Test
    void aStationThatIsPlayingThoughItsLoadFailedIsNotOwed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            failPlays(relay, 3);
            atPlay(relay, 3, () -> relay.rig.sonos.transportOf(1, TransportState.PLAYING));

            relay.tick();

            assertThat(relay.plays.rooms().of(ONE).owed).isNull();
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void anOwedRoomThatIsStillChangingStateIsNotSentToUntilItSettles() throws Exception {
        try (RelayRig relay = quiet()) {
            failPlays(relay, 2);
            relay.tick();
            relay.stations.get(0).silence = Duration.ZERO;
            relay.rig.sonos.transportOf(1, TransportState.TRANSITIONING);
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(5));

            relay.tick();

            assertThat(sends(relay)).isEmpty();
            assertThat(relay.plays.rooms().of(ONE).owed).isNotNull();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"moved on", "owed", "another address"})
    void aLeftOverRoomStopsBeingOneWhenThereIsNothingLeftForRecoveryToDo(String why) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            RelayEdgeTest.leftOver(relay, RelayRig.id());
            switch (why) {
                case "moved on" -> relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);
                case "owed" -> relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
                default -> relay.rig.sonos.favouritesAre(
                    new CallResult.Ok<>(RelayRig.favourites("x-sonosapi-stream:s9")));
            }

            relay.tick();

            assertThat(relay.plays.rooms().of(ONE).leftOver).isEqualTo("another address".equals(why));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"busy elsewhere", "backing off", "grouped away", "working"})
    void aMoveWaitsOrIsDroppedUntilTheRoomCanTakeIt(String why) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> {
                var room = relay.plays.rooms().of(ONE);
                switch (why) {
                    case "backing off" -> room.failed(() -> true);
                    case "grouped away" -> room.intent = null;
                    default -> room.claim();
                }
            });
            relay.playsDirectly(1);
            relay.tick();
            relay.tick();
            if ("working".equals(why)) {
                // Free to be sent to, but a read or a wait is still running for it.
                var room = relay.plays.rooms().of(ONE);
                room.release();
                room.startWork();
                relay.tick();
            }

            assertThat(relay.loads()).isEmpty();
            // A move is noted only for a room that nothing is under way for; backing off, it is noted and waits.
            var room = relay.plays.rooms().of(ONE);
            assertThat(room.pending != null).isEqualTo("backing off".equals(why));
            room.release();
            room.settled();
            if ("working".equals(why)) {
                room.endWork();
            }
            relay.tick();

            assertThat(relay.loads()).hasSize("grouped away".equals(why) ? 0 : 1);
        }
    }

    @Test
    void aRoomThatHasReportedNoMediaTeachesNothingAndTheDirectoryKnowsWhatItCanServe() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
            relay.tick();
            assertThat(relay.stations).isEmpty();

            Current.stale(relay.directory, "id");
            assertThat(relay.directory.servable(RelayKey.of("id", "uri"))).isFalse();
            relay.directory.learn("id", "uri", new StationAddress("https://stream.example.com/one"));
            assertThat(relay.directory.servable(RelayKey.of("id", "uri"))).isTrue();
            Current.unsuitable(relay.directory, "id");
            assertThat(relay.directory.servable(RelayKey.of("id", "uri"))).isFalse();
        }
    }

    @Test
    void theStationIsLearnedForTheFavouriteThisServiceStartedWhenTwoShareAnAddress() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.states.favouritesLoaded(List.of(
                RelayRig.radio(RelayRig.OTHER, "Radio Two", RelayRig.URI),
                RelayRig.radio(RelayRig.FAVOURITE, "Radio One", RelayRig.URI)));

            relay.tick();

            assertThat(relay.directory.station(StationIds.of(RelayRig.id(), null))).isPresent();
            assertThat(relay.stations).hasSize(1);
        }
    }

    @Test
    void aTickRightAfterAReloadDoesNotActOnTheAddressItHasJustReplaced() throws Exception {
        try (RelayRig relay = quiet()) {
            relay.tick();
            int before = relay.reloads().size();

            // No event has arrived from the speaker yet.
            relay.tick();

            assertThat(relay.reloads()).hasSize(before);
        }
    }

    private static RelayKey named(String favouriteId) {
        return new RelayKey(favouriteId, "0000000000000000");
    }
}
