package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.gregochr.home.sonos.device.PlayerId;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.StationIds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeStation;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The brakes on moving a room to the relay (docs/STEP-11.md 3.2): a room whose speaker will not take the station is
 * not moved over and over, and nothing is moved just after a command.
 */
class RelayBrakesTest {

    private static final String RELAY_LOAD = "load(1,relay,play)";

    private static RelayRoom room(RelayRig relay, int player) {
        return relay.plays.rooms().of(FakeIds.player(player));
    }

    private static String key(RelayRig relay, int player) {
        return relay.rig.room(player).path().substring("rooms/".length());
    }

    private static long moves(RelayRig relay) {
        return relay.loads().stream().filter(RELAY_LOAD::equals).count();
    }

    private static void failsEveryPlay(RelayRig relay) {
        relay.rig.sonos.failAlways(Step.PLAY, 1, new CallResult.TimedOut<>(Step.PLAY));
    }

    @Test
    void aRoomWhoseMoveEndedOwedIsNotMovedAgainOnceItIsStartedOnItsOwnAddress() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            failsEveryPlay(relay);
            relay.tick();
            relay.rig.sonos.healAll();
            relay.advance(Duration.ofSeconds(5));
            relay.tick();
            relay.reportsBack(1);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
            failsEveryPlay(relay);

            relay.advance(Duration.ofSeconds(61));
            relay.tick();
            relay.tick();

            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    @Test
    void aMoveNotedWhileTheFirstRunsIsNotMadeAfterItFailed() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            AtomicReference<Gate> read = new AtomicReference<>();
            relay.duringVerdict(() -> read.set(relay.rig.sonos.hold(Step.TRANSPORT_INFO, 1)));
            relay.playsDirectly(1);
            failsEveryPlay(relay);
            relay.supervisor.tick();
            read.get().awaitEntered();
            relay.supervisor.tick();
            read.get().release();
            relay.settle();
            relay.reportsBack(1);
            relay.advance(Duration.ofSeconds(61));
            relay.tick();

            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    @Test
    void aMoveNotedIsNotMadeToAStationTheRoomHasSinceComeOff() {
        try (RelayScript script = new RelayScript(1)) {
            var relay = script.relay;
            playsDirectly(relay);
            var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
            var station = relay.directory.learn(RelayRig.id(), RelayRig.URI,
                new StationAddress("https://stream.example.com/one"));
            relay.directory.judged(identity, station, Verdict.SUITABLE);
            RelayRoom room = room(relay, 1);
            room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
            room.pending = new RelayRoom.Pending(identity, () -> true);
            room.left = station;

            script.learning.movePending();

            assertThat(script.sent).isEmpty();
        }
    }

    @Test
    void theMarkOfAReadIsMadeBeforeItIsAskedWhetherOneIsWanted() throws Exception {
        try (RelayScript script = new RelayScript(1)) {
            playsDirectly(script.relay);
            Thread watching = new Thread(() -> script.learning.watch(RelayScript.player(1)));
            synchronized (script.relay.directory) {
                watching.start();
                Eventually.await("the read to reach the directory",
                    () -> watching.getState() == Thread.State.BLOCKED);

                assertThat(script.learning.reading).hasSize(1);
            }
            watching.join();
            assertThat(script.learning.reading).isEmpty();
        }
    }

    private static void playsDirectly(RelayRig relay) {
        relay.rig.sonos.transportOf(1, TransportState.PLAYING);
        relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
        room(relay, 1).media = RelayRig.URI;
        room(relay, 1).transport = TransportState.PLAYING;
    }

    @Test
    void aReadThatIsNotTakenOnLeavesNoMarkAndNoRoomAtWork() {
        try (RelayScript script = new RelayScript(1)) {
            var relay = script.relay;
            var learning = new RelayLearning(relay.directory, relay.plays, script.reloads, relay.counts,
                relay.rig.states, relay.rig.sonos, task -> {
                    throw new RejectedExecutionException("shutting down");
                }, relay.rig.time.ticker());
            playsDirectly(relay);

            learning.watch(RelayScript.player(1));

            assertThat(learning.reading).isEmpty();
            assertThat(room(relay, 1).working()).isFalse();
        }
    }

    /** A room that plays radio one directly, paused when its station was judged, and so not yet moved. */
    private static void pausedAtTheVerdict(RelayRig relay) throws Exception {
        relay.duringVerdict(() -> relay.shows(1, TransportState.PAUSED, RelayRig.URI));
        relay.playsDirectly(1);
        relay.tick();
    }

    private static void press(RelayRig relay, String command) throws Exception {
        String lounge = key(relay, 1);
        switch (command) {
            case "play" -> relay.commands.transport(lounge, TransportSpec.Action.PLAY, "test");
            case "pause" -> relay.commands.transport(lounge, TransportSpec.Action.PAUSE, "test");
            case "next" -> relay.commands.transport(lounge, TransportSpec.Action.NEXT, "test");
            case "volume" -> relay.commands.volumeStep(lounge, VolumeStepSpec.Direction.UP, "test");
            case "set volume" -> relay.commands.setVolume(lounge, Bodies.json("{\"volume\":20}"), "test");
            case "mute" -> relay.commands.mute(lounge, MuteSpec.Action.MUTE, "test");
            case "group volume" -> relay.commands.groupVolume(lounge, Bodies.json("{\"volume\":20}"), "test");
            case "ramp" -> relay.commands.ramp(lounge, Bodies.json("""
                {"rampKey":"r1","curve":"linear","from":20,"to":10,"durationMs":1000}"""), "test");
            case "cancel ramp" -> relay.commands.cancelRamp(lounge, null);
            case "ungroup" -> relay.commands.ungroup(lounge, "test");
            default -> relay.commands.volumeStep(key(relay, 2), VolumeStepSpec.Direction.UP, "test");
        }
        relay.settle();
    }

    @ParameterizedTest
    @ValueSource(strings = {"play", "pause", "next", "volume", "set volume", "mute", "group volume", "cancel ramp",
        "ungroup", "through another room"})
    void nothingIsMovedUntilTenSecondsAfterTheLastCommandOfAnyKind(String command) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.ramping(1, 2))) {
            if ("through another room".equals(command)) {
                relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            }
            pausedAtTheVerdict(relay);
            press(relay, command);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);

            relay.tick();
            relay.advance(Duration.ofMillis(9_999));
            relay.tick();
            assertThat(moves(relay)).isZero();

            relay.advance(Duration.ofMillis(1));
            relay.tick();
            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    /** Either takes the room off its station, so the wait is read where every move asks for it. */
    @ParameterizedTest
    @ValueSource(strings = {"stream", "item"})
    void aStreamOrAnItemIsAPressToo(String command) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            List<PlayerId> lounge = List.of(RelayScript.player(1));
            if ("stream".equals(command)) {
                relay.commands.stream(key(relay, 1), Bodies.json("""
                    {"url":"http://h.example.com/s","title":"A stream"}"""), "test");
            } else {
                relay.commands.item(key(relay, 1), Bodies.json("""
                    {"item":{"provider":"apple-music","type":"album","id":"1234567890"}}"""), "test");
            }
            relay.settle();

            relay.advance(Duration.ofMillis(9_999));
            assertThat(relay.counts.settled(lounge, id -> false)).isFalse();

            relay.advance(Duration.ofMillis(1));
            assertThat(relay.counts.settled(lounge, id -> false)).isTrue();
        }
    }

    @Test
    void theSameFavouritePressedAgainBeforeItsStationIsKnownWaitsTenSecondsToo() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> {
                try {
                    relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
                    relay.settle();
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            });
            relay.playsDirectly(1);
            relay.tick();
            assertThat(moves(relay)).isZero();

            relay.advance(Duration.ofSeconds(10));
            relay.tick();

            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    @Test
    void severalPressesInARowPushTheMoveBackEachTime() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            pausedAtTheVerdict(relay);
            for (int presses = 0; presses < 3; presses++) {
                press(relay, "volume");
                relay.advance(Duration.ofSeconds(9));
            }
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            relay.tick();
            assertThat(moves(relay)).isZero();

            relay.advance(Duration.ofSeconds(1));
            relay.tick();

            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    @Test
    void aCommandThatStillRunsHoldsTheMoveBackHoweverLongAgoItWasAccepted() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            pausedAtTheVerdict(relay);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            Gate play = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.commands.transport(key(relay, 1), TransportSpec.Action.PLAY, "test");
            play.awaitEntered();
            relay.advance(Duration.ofSeconds(11));

            relay.supervisor.tick();

            assertThat(room(relay, 1).pending).isNull();
            assertThat(room(relay, 1).busy()).isFalse();
            play.release();
            relay.settle();
            relay.tick();
            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"volume", "set volume", "mute"})
    void volumeAndMuteAfterTheDecisionDoNotCancelTheMove(String command) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.duringVerdict(() -> relay.judgeAtOnce = false);
            relay.playsDirectly(1);
            relay.tick();
            press(relay, command);

            relay.releaseJudges();
            relay.settle();

            assertThat(moves(relay)).isEqualTo(1);
        }
    }

    private static final String SHARED = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292&sn=1";
    private static final String FIRST = "FV:2/11";

    /** Room 1 plays the favourite of a station, the station is learned and room 1 moved. */
    private static RelayRig shared(int... players) throws Exception {
        RelayRig relay = RelaySharedStationTest.rig(players);
        RelaySharedStationTest.lists(relay, RelayRig.radio(FIRST, "Calm", SHARED));
        RelaySharedStationTest.plays(relay, 1, FIRST, SHARED);
        relay.tick();
        relay.reportsBack(1);
        return relay;
    }

    /** The first wait for audio fails, but only after the same station has been pressed and has played. */
    private static void pressedWhileTheFirstWaits(RelayRig relay, FakeStation station, int presser) {
        station.onAwaitAudio(() -> {
            station.onAwaitAudio(() -> { });
            station.audio = true;
            try {
                relay.rig.runQueued(presser, relay.spec());
            } catch (Exception e) {
                throw new AssertionError(e);
            }
            station.audio = false;
        });
    }

    private static void assertServed(RelayRig relay, int player) {
        String address = relay.rig.sonos.mediaNow(player);
        assertThat(address).startsWith("x-rincon-mp3radio:");
        assertThat(relay.directory.served(RelayUris.key(address).orElseThrow())).isPresent();
    }

    @Test
    void theStationPressedWhileARoomsMoveWaitsForAudioIsServedAfterTheMoveGivesUp() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> {
                station.audio = false;
                pressedWhileTheFirstWaits(relay, station, 1);
            };
            relay.playsDirectly(1);

            relay.tick();

            assertServed(relay, 1);
        }
    }

    @Test
    void theSameStationPressedByAnotherRoomOfTheGroupIsServedAfterTheFirstPlayGivesUp() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1, 2))) {
            relay.rig.sonos.publish(Topologies.grouped(2, 1, 2));
            relay.moved(1);
            var station = relay.stations.getFirst();
            station.listening(false);
            station.audio = false;
            pressedWhileTheFirstWaits(relay, station, 2);
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));

            relay.rig.runQueued(1, relay.spec());

            assertThat(relay.directory.station(StationIds.of(RelayRig.id(), null))).contains(station);
        }
    }

    @Test
    void anotherRoomsFailureBetweenAPlayAndItsCheckLeavesTheAddressServed() throws Exception {
        try (RelayRig relay = shared(1, 2)) {
            RelaySharedStationTest.plays(relay, 2, FIRST, SHARED);
            relay.shows(2, TransportState.PLAYING, "x-rincon-queue:1");
            relay.rig.runQueued(2, relay.spec());
            room(relay, 2).check = null;
            relay.stations.getFirst().listening(false);
            var known = relay.directory.offer(FavouriteIds.of(FIRST)).orElseThrow();

            relay.plays.noAudioInTime(FavouriteIds.of(FIRST), known);

            assertThat(relay.directory.served(RelayUris.key(known.relayUri()).orElseThrow())).isPresent();
        }
    }

    @Test
    void aRoomWithAnOpenCheckIsNotGivenItsAddressQuietly() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.connected = false;
            // Never heard: no report says that it plays.
            relay.playsDirectly(1);
            relay.tick();
            String relayed = relay.rig.sonos.mediaNow(1);
            var identity = StationIds.of(RelayRig.id(), null);
            relay.directory.unsuitable(identity, relay.stations.getFirst());
            relay.shows(1, TransportState.STOPPED, relayed);

            relay.tick();
            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(relayed);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @Test
    void aQuietLoadDecidedWhileAPlayRunsIsNotSentAfterIt() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            var station = relay.stations.getFirst();
            station.connected = false;
            String relayed = relay.rig.sonos.mediaNow(1);
            relay.shows(1, TransportState.STOPPED, relayed);
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
            Gate play = relay.rig.sonos.hold(Step.PLAY, 1);
            relay.commands.favourite(key(relay, 1), RelayRig.ALIAS, null, "test");
            play.awaitEntered();
            relay.directory.stale(StationIds.of(RelayRig.id(), null), station);
            relay.supervisor.tick();
            // The speaker takes the Play and still reads STOPPED, as one that cannot connect does.
            relay.rig.sonos.onCall(call -> {
                if ("playing(1)".equals(call)) {
                    relay.rig.sonos.transportOf(1, TransportState.STOPPED);
                }
            });

            play.release();
            relay.settle();
            relay.advance(Duration.ofSeconds(6));
            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(RelayRig.URI);
            assertThat(relay.rig.sonos.transportNow(1)).isEqualTo(TransportState.PLAYING);
        }
    }

    @ParameterizedTest
    @CsvSource({"PAUSED, false", "PAUSED, true", "STOPPED, false", "STOPPED, true"})
    void aQuietRoomOnAStationThatIsOutOfDateAndUnheardIsGivenItsOwnAddressQuietly(TransportState state,
            boolean heard) throws Exception {
        try (RelayRig relay = shared(1)) {
            relay.advance(Duration.ofSeconds(6));
            relay.tick();
            String relayed = relay.rig.sonos.mediaNow(1);
            relay.shows(1, state, relayed);
            var identity = relay.directory.identity(FavouriteIds.of(FIRST), SHARED);
            relay.stations.getFirst().listening(heard);
            relay.directory.stale(identity, relay.stations.getFirst());

            relay.tick();

            assertThat(relay.rig.sonos.mediaNow(1)).isEqualTo(heard ? relayed : SHARED);
            assertThat(relay.rig.sonos.transportNow(1)).isNotEqualTo(TransportState.PLAYING);
        }
    }
}
