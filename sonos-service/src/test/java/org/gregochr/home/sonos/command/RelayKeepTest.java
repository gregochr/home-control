package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A room is never left on a relay address nothing stands behind (docs/STEP-11.md 3.5). */
class RelayKeepTest {

    private static final String BACK = "load(1,own,play)";

    private static List<String> relayPlays(RelayRig relay) {
        return relay.rig.sonos.calls().stream().filter(call -> call.startsWith("playFavourite(")).toList();
    }

    /** A room on the relay whose speaker has not connected, five seconds from being checked. */
    private static RelayRig unconnected() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.onNewStation = station -> station.connected = false;
        relay.moved(1);
        relay.rig.sonos.clearCalls();
        relay.advance(Duration.ofSeconds(5));
        return relay;
    }

    @Test
    void aReloadThatFailsLeavesTheConnectionCheckToTryAgain() throws Exception {
        try (RelayRig relay = unconnected()) {
            relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
            relay.tick();
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(relay.relayUri());

            relay.advance(Duration.ofSeconds(5));
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @ParameterizedTest
    @CsvSource({"PLAYING, 'load(1,own,play)'", "STOPPED, 'load(1,own,play)'"})
    void aSkipBeforeTheCheckAsksForMusicSoAStoppedRoomIsStillStarted(TransportState now, String load)
        throws Exception {
        try (RelayRig relay = unconnected()) {
            relay.commands.transport("room_1", TransportSpec.Action.NEXT, "test");
            relay.settle();
            relay.rig.sonos.transportOf(1, now);
            relay.advance(Duration.ofSeconds(9));
            relay.tick();
            assertThat(relay.loads()).as("the press has its ten seconds").isEmpty();
            relay.advance(Duration.ofSeconds(1));

            relay.tick();

            assertThat(relay.loads()).containsExactly(load);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void aRoomPausedInTheSonosAppBeforeTheCheckIsGivenItsStationAndLeftPaused() throws Exception {
        try (RelayRig relay = unconnected()) {
            relay.rig.sonos.transportOf(1, TransportState.PAUSED);

            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,own,keep)");
        }
    }

    @Test
    void theConnectionCheckEndsWhenTheRoomIsFoundToHoldSomethingElse() throws Exception {
        try (RelayRig relay = unconnected()) {
            relay.rig.sonos.loadedOf(1, "x-rincon-queue:1", null);
            relay.tick();
            assertThat(relay.reloads()).hasSize(2);

            // The move's debt is looked at once more, by a read, and is then over; no report said what the room holds.
            relay.advance(Duration.ofMinutes(2));
            relay.tick();
            relay.advance(Duration.ofMinutes(2));
            relay.tick();

            assertThat(relay.reloads()).hasSize(3);
            assertThat(relay.loads()).isEmpty();
            assertThat(relay.plays.rooms().of(RelayScript.player(1)).owed).isNull();
        }
    }

    @Test
    void aPlayWhoseRelayClosedWhileItsStationWasOpenedGoesDirect() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.stations.get(0).onAwaitAudio(() -> close(relay, Duration.ZERO));
            relay.rig.sonos.clearCalls();

            relay.rig.runQueued(1, relay.spec());

            assertThat(relayPlays(relay)).containsExactly("playFavourite(1)");
        }
    }

    private static void close(RelayRig relay, Duration patience) {
        try {
            relay.plays.close(patience);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void aMoveWhoseRelayClosedWhileItReadTheSpeakerIsDropped() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);
            relay.tick();
            Gate read = relay.rig.sonos.hold(Step.TRANSPORT_INFO, 1);
            relay.judges.forEach(judge -> new Thread(judge).start());
            read.awaitEntered();

            close(relay, Duration.ZERO);
            read.release();
            relay.settle();

            assertThat(relay.loads()).isEmpty();
        }
    }

    @Test
    void closingWaitsForASendThatIsUnderWay() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            CountDownLatch sending = new CountDownLatch(1);
            CountDownLatch finish = new CountDownLatch(1);
            AtomicBoolean sent = new AtomicBoolean();
            Thread sender = new Thread(() -> relay.plays.send(FakeIds.player(1), RelayKeys.listed(), () -> {
                sending.countDown();
                await(finish);
                sent.set(true);
                return null;
            }, () -> null));
            sender.start();
            await(sending);
            AtomicBoolean closedAfterTheSend = new AtomicBoolean();
            Thread closer = new Thread(() -> {
                close(relay, Duration.ofSeconds(30));
                closedAfterTheSend.set(sent.get());
            });
            closer.start();
            Eventually.await("shutdown to wait", () -> closer.getState() == Thread.State.TIMED_WAITING
                || closer.getState() == Thread.State.TERMINATED);

            finish.countDown();
            closer.join();

            assertThat(closedAfterTheSend).isTrue();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    /** The relay has the room, and then the favourite is deleted. */
    private static RelayRig deleted() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.moved(1);
        List<Favourite> others =
            List.of(RelayRig.radio(RelayRig.OTHER, "Radio Two", RelayRig.OTHER_URI));
        relay.rig.sonos.favouritesAre(new CallResult.Ok<>(others));
        relay.rig.states.favouritesLoaded(others);
        relay.rig.sonos.clearCalls();
        return relay;
    }

    @Test
    void aFavouriteDeletedWhilePlayingStillMapsAndFallsBackToItsCopy() throws Exception {
        try (RelayRig relay = deleted()) {
            relay.reportsBack(1);
            assertThat(relay.reported(1).toString()).doesNotContain("/radio/");
            String key = relay.reported(1).mediaKey();
            relay.stations.get(0).silence = Duration.ofSeconds(10);
            int asked = relay.rig.refreshCount();

            relay.tick();
            relay.reportsBack(1);

            assertThat(relay.loads()).containsExactly(BACK);
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            assertThat(relay.reported(1).mediaKey()).isEqualTo(key);
            assertThat(relay.rig.refreshCount()).isEqualTo(asked + 1);
        }
    }

    @Test
    void aFavouriteDeletedWhilePlayingIsStillHandedBack() throws Exception {
        try (RelayRig relay = deleted()) {
            relay.supervisor.giveBack(Duration.ZERO);
            relay.settle();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @ParameterizedTest
    @EnumSource(names = {"PAUSED", "STOPPED"})
    void aQuietRoomWhoseStationStopsBeingServableIsGivenItsFavouriteWithoutPlaying(TransportState state)
        throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            relay.shows(1, state, relay.relayUri());
            relay.tick();
            assertThat(relay.loads()).containsExactly("load(1,relay,play)");
            Current.unsuitable(relay.directory, RelayRig.id());

            relay.tick();

            assertThat(relay.loads()).containsExactly("load(1,relay,play)", "load(1,own,keep)");
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
        }
    }

    @Test
    void aStationThatOthersListenToIsNotForgottenForOnePlayThatGotNoAudio() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.moved(1);
            var station = relay.stations.get(0);
            station.listening(true);
            station.audio = false;
            relay.rig.sonos.clearCalls();

            relay.playsDirectly(2);

            assertThat(relayPlays(relay)).containsExactly("playFavourite(2)");
            assertThat(relay.directory.station(StationIds.of(RelayRig.id(), null))).contains(station);
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            // Learned again at once from the room playing directly, and it fails again: it rests.
            relay.tick();
            assertThat(relay.loads()).isEmpty();
            station.audio = true;
            relay.advance(Duration.ofSeconds(31));
            relay.tick();
            assertThat(relay.directory.offer(RelayRig.id())).isEmpty();
            // Read again after the rest: the same address, so the same station, offered again.
            relay.advance(Duration.ofMinutes(5));
            relay.tick();
            assertThat(relay.stations).hasSize(1);
            assertThat(relay.directory.offer(RelayRig.id())).isPresent();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aRoomLeftOverStopsBeingOneAsSoonAsThisServicePlaysThere(boolean stream) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1), false)) {
            RelayEdgeTest.leftOver(relay, RelayRig.id());
            var room = relay.plays.rooms().of(FakeIds.player(1));
            assertThat(room.leftOver).isTrue();

            PlaySpec spec = stream ? new StreamSpec(StreamUrls.target(
                "http://stream.example.com/one", "Radio One"), null, null) : relay.spec();
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(
                FavouritePlay.played(RelayRig.URI)));
            relay.rig.runQueued(1, spec);

            assertThat(room.leftOver).isFalse();
        }
    }

    @Test
    void threePlaysThatFailedThroughTheRelayLeaveItAloneForAnHour() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.directory.judged(StationIds.of(RelayRig.id(), null), relay.directory.learn(RelayRig.id(),
                RelayRig.URI,
                new StationAddress("https://stream.example.com/one")), Verdict.SUITABLE);
            relay.listed();
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(
                FavouritePlay.played(RelayRig.URI)));

            for (int i = 0; i < 3; i++) {
                assertThat(relay.directory.status()).isEqualTo("on");
                relay.rig.sonos.failNext(Step.SET_URI, 1, new CallResult.TimedOut<>(Step.SET_URI));
                assertThat(relay.rig.runQueued(1, relay.spec()))
                    .isInstanceOf(Outcome.Succeeded.class);
                assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            }

            assertThat(relay.directory.status()).isEqualTo("unreachable");
        }
    }
}
