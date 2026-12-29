package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What goes wrong part of the way through: every case leaves the room as it is or plays it directly. */
class RelayEdgeTest {

    private static final String OLD = "x-rincon-mp3radio://192.0.2.99:8791/radio/";

    private static CallResult.TimedOut<Object> timedOut(Step step) {
        return new CallResult.TimedOut<>(step);
    }

    static void leftOver(RelayRig relay, String favouriteId) {
        String old = OLD + favouriteId + "-0000000000000000";
        relay.listed();
        relay.rig.sonos.transportOf(1, TransportState.PLAYING);
        relay.rig.sonos.loadedOf(1, old, null);
        relay.rig.sonos.report(1, new PlayerReport(TransportState.PLAYING, old, SourceKind.RADIO, null, null, null,
            TrackState.ABSENT, null, null, null));
    }

    @ParameterizedTest
    @EnumSource(names = {"BROWSE", "READ_TOPOLOGY", "TRANSPORT_INFO"})
    void aReloadWhoseReadsFailSendsNothing(Step step) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            leftOver(relay, RelayRig.id());
            relay.rig.sonos.failAlways(step, 1, timedOut(step));

            relay.tick();

            assertThat(relay.reloads()).hasSize(1);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aLeftOverAddressOfNoListedFavouriteIsClearedOnceAndNotPlayed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.listed();
            leftOver(relay, "fedcba9876543210");

            relay.tick();
            relay.reportsBack(1);
            relay.advance(Duration.ofMinutes(2));
            relay.tick();

            assertThat(relay.reloads()).hasSize(1);
            assertThat(relay.rig.sonos.calls()).contains("clear(1)").doesNotContain("play(1)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEmpty();
        }
    }

    @Test
    void aLeftOverRoomIsGivenUpAfterFiveTries() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            leftOver(relay, RelayRig.id());
            relay.rig.sonos.failAlways(Step.SET_URI, 1, timedOut(Step.SET_URI));

            for (int i = 0; i < 6; i++) {
                relay.tick();
                relay.advance(Duration.ofSeconds(61));
            }

            // The recovery, whose load may yet have arrived, then the tries at the music it then owes.
            assertThat(relay.reloads()).hasSize(1 + RelayCollector.OWED_TRIES);
        }
    }

    @Test
    void aStationIsNotLearnedFromAReadThatFailsAndIsReadAgainAfterThirtySeconds() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.failNext(Step.TRANSPORT_INFO, 1, timedOut(Step.TRANSPORT_INFO));

            relay.tick();
            relay.tick();
            assertThat(relay.stations).isEmpty();
            relay.advance(Duration.ofSeconds(31));
            relay.tick();

            assertThat(relay.stations).hasSize(1);
        }
    }

    @Test
    void aTrackWithNoAddressIsNotAskedAgainForFiveMinutes() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.reportsTrack(1, "x-sonos-mms:nothing");

            relay.tick();
            relay.reportsTrack(1, RelayRig.TRACK);
            relay.advance(Duration.ofMinutes(4));
            relay.tick();
            assertThat(relay.stations).isEmpty();
            relay.advance(Duration.ofMinutes(2));
            relay.tick();

            assertThat(relay.stations).hasSize(1);
        }
    }

    @Test
    void aStationWithNoAudioWhenTheRoomWouldMoveIsNoLongerOffered() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.audio = false;
            relay.playsDirectly(1);

            relay.tick();

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            assertThat(relay.directory.wantsLearning(RelayRig.id(), RelayRig.URI)).isTrue();
        }
    }

    @Test
    void aVerdictThatArrivesWhileTheRoomRebuffersMovesItOncePlayingAgain() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> relay.shows(1, TransportState.TRANSITIONING, RelayRig.URI));
            relay.playsDirectly(1);
            relay.tick();

            relay.tick();
            assertThat(relay.loads()).isEmpty();
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
        }
    }

    @Test
    void aRoomPausedBeforeItsMoveIsMovedOnlyOnceItPlaysAgain() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> relay.shows(1, TransportState.PAUSED, RelayRig.URI));
            relay.playsDirectly(1);
            relay.tick();
            assertThat(relay.loads()).isEmpty();

            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
        }
    }

    @Test
    void aReloadOfARoomThatLeftTheCatalogueIsNotQueued() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            leftOver(relay, RelayRig.id());
            relay.rig.sonos.publish(Topologies.of(1, 2));

            relay.supervisor.tick();

            assertThat(relay.reloads()).isEmpty();
        }
    }

    @Test
    void aSpeakerGoneFromTheHouseholdIsNotCheckedForItsConnection() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.onNewStation = station -> station.connected = false;
            relay.moved(1);
            relay.rig.sonos.publish(Topologies.of(1, 2));
            relay.rig.sonos.clearCalls();
            relay.advance(Duration.ofSeconds(6));

            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void aSecondTickWhileOneRunsDoesNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            var second = new Thread(relay.supervisor::tick);
            relay.onNewStation = station -> station.onAwaitVerdict(() -> {
                second.start();
                join(second);
                assertThat(relay.stations).hasSize(1);
            });

            relay.tick();

            assertThat(relay.stations).hasSize(1);
        }
    }

    private static void join(Thread thread) {
        try {
            thread.join();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aPlayOfAStreamForgetsWhatWasRelayed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);

            relay.plays.played(FakeIds.player(1), new StreamSpec(null, null, null),
                FavouritePlay.played("http://h.example.com/s"), null);

            assertThat(relay.plays.rooms().of(FakeIds.player(1)).intent).isNull();
        }
    }

    @Test
    void anIntentSeenIsForgottenWhenTheRoomIsLoadedWithSomethingElse() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.plays.observed(FakeIds.player(1), relay.relayUri());

            relay.plays.observed(FakeIds.player(1), "x-rincon-queue:1");

            assertThat(relay.plays.rooms().of(FakeIds.player(1)).intent).isNull();
        }
    }

    @Test
    void anIntentNotYetSeenOutlivesAReportOfSomethingElse() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
            relay.rig.runQueued(1, relay.spec());

            relay.plays.observed(FakeIds.player(1), "x-rincon-queue:1");

            assertThat(relay.plays.rooms().of(FakeIds.player(1)).intent).isNotNull();
        }
    }

    @Test
    void aLeftOverAddressOfAFavouriteThatNowHasNoUriIsCleared() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            relay.rig.states.favouritesLoaded(RelayRig.favourites(null));
            leftOver(relay, RelayRig.id());
            relay.rig.sonos.favouritesAre(new CallResult.Ok<>(RelayRig.favourites(null)));

            relay.tick();

            assertThat(relay.rig.sonos.calls()).contains("clear(1)").doesNotContain("play(1)");
        }
    }

    @Test
    void aRoomWhoseReloadFailsIsNotTriedAgainForFiveSeconds() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.hungUp = true;
            relay.moved(1);
            Current.replaced(relay.directory, RelayRig.id());
            relay.rig.sonos.failAlways(Step.PLAY, 1, timedOut(Step.PLAY));
            int before = relay.reloads().size();

            relay.tick();
            relay.tick();
            relay.advance(Duration.ofSeconds(4));
            relay.tick();
            assertThat(relay.reloads()).hasSize(before + 1);
            relay.advance(Duration.ofSeconds(2));
            relay.tick();

            assertThat(relay.reloads()).hasSize(before + 2);
        }
    }

    @Test
    void aFavouriteStartedInTheSonosAppIsLearnedButItsRoomIsNeverMoved() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);

            relay.tick();
            relay.tick();

            assertThat(relay.stations).hasSize(1);
            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void nothingIsLearnedFromARoomThatIsNotPlayingRadio() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.listed();
            relay.shows(1, TransportState.STOPPED, RelayRig.URI);
            relay.tick();
            relay.shows(1, TransportState.PLAYING, "x-rincon-queue:1");
            relay.tick();

            assertThat(relay.stations).isEmpty();
        }
    }

    @Test
    void aRoomWhoseSpeakerReadsSomethingElseTeachesNothing() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.rig.sonos.loadedOf(1, RelayRig.OTHER_URI, RelayRig.TRACK);

            relay.tick();

            assertThat(relay.stations).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"unlisted", "media", "direct", "closed"})
    void aMoveThatIsWaitingIsDroppedWhenTheRoomNoLongerAsksForIt(String why) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> drop(relay, why));
            relay.playsDirectly(1);

            relay.tick();
            relay.tick();

            assertThat(relay.loads()).isEmpty();
        }
    }

    private static void drop(RelayRig relay, String why) {
        try {
            dropChecked(relay, why);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private static void dropChecked(RelayRig relay, String why) throws Exception {
        switch (why) {
            case "unlisted" -> relay.rig.states.favouritesLoaded(RelayRig.favourites(null));
            case "media" -> relay.shows(1, TransportState.PLAYING, "x-rincon-queue:1");
            case "direct" -> {
                for (int i = 0; i < RelayRoom.RELOADS_MOST; i++) {
                    relay.plays.rooms().of(FakeIds.player(1)).reloaded();
                }
            }
            default -> relay.plays.close(Duration.ZERO);
        }
    }

    @Test
    void aRampInstalledWhileTheReloadReadsKeepsTheMoveForLater() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            relay.playsDirectly(1);
            relay.rig.sonos.volumeOf(2, 40);
            relay.rig.sonos.report(2, Bodies.volume(40));
            Gate gate = relay.rig.sonos.hold(Step.BROWSE, 1);
            relay.supervisor.tick();
            gate.awaitEntered();
            String key = relay.rig.room(2).path().substring("rooms/".length());
            relay.commands.ramp(key, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":40,"to":20,"durationMs":5000}"""), "test");
            Eventually.await("the ramp", () -> relay.rig.queues.ledger().ramp(relay.rig.room(2)).isPresent());
            gate.release();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
            assertThat(relay.reloads()).hasSize(1);
        }
    }

    @Test
    void shutdownDoesNotWaitForeverForATickThatIsStuck() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            CountDownLatch stuck = new CountDownLatch(1);
            CountDownLatch free = new CountDownLatch(1);
            relay.onNewStation = station -> station.onAwaitVerdict(() -> {
                stuck.countDown();
                await(free);
            });
            Thread tick = new Thread(relay.supervisor::tick);
            tick.start();
            await(stuck);

            relay.supervisor.giveBack(Duration.ofMillis(50));

            assertThat(relay.plays.closed()).isTrue();
            assertThat(tick.isAlive()).isTrue();
            free.countDown();
            join(tick);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("The latch was never opened");
            }
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
