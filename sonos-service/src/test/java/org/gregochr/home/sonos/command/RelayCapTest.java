package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * However long one play lasts and whatever goes wrong, it is moved to the relay at most twice (docs/STEP-11.md 3.2):
 * at most four gaps for a play that started directly, five for one that started through the relay. Every load that
 * stops the music counts, moves out and ways back alike.
 */
class RelayCapTest {

    private static final String OUT = "load(1,relay,play)";
    private static final String BACK = "load(1,own,play)";
    private static final int STEP_SECONDS = 5;

    private static RelayRoom room(RelayRig relay) {
        return relay.plays.rooms().of(FakeIds.player(1));
    }

    private static long count(RelayRig relay, String load) {
        return relay.loads().stream().filter(load::equals).count();
    }

    /** What the music does in the room, step by step, over some hours; each entry is when a load stopped it. */
    private static List<Integer> run(RelayRig relay, int hours, Step each) throws Exception {
        List<Integer> interrupted = new ArrayList<>();
        long seen = 0;
        for (int second = 0; second < hours * 3_600; second += STEP_SECONDS) {
            each.at(second);
            // A room left silent hears no gap when it is started again.
            boolean heard = relay.rig.sonos.transportNow(1) == TransportState.PLAYING;
            relay.tick();
            long now = count(relay, OUT) + count(relay, BACK);
            for (; seen < now; seen++) {
                if (heard) {
                    interrupted.add(second);
                }
            }
            relay.reportsBack(1);
            relay.advance(Duration.ofSeconds(STEP_SECONDS));
        }
        return interrupted;
    }

    private interface Step {
        void at(int second) throws Exception;
    }

    private static void assertNeverMoreThanInAnyQuarterHour(List<Integer> interrupted, int most) {
        for (Integer from : interrupted) {
            assertThat(interrupted.stream().filter(at -> at >= from && at < from + 900).count())
                .isLessThanOrEqualTo(most);
        }
    }

    private static void failsEveryPlay(RelayRig relay) {
        relay.rig.sonos.failAlways(org.gregochr.home.sonos.device.Step.PLAY, 1,
            new CallResult.TimedOut<>(org.gregochr.home.sonos.device.Step.PLAY));
    }

    @Test
    void aSpeakerThatFailsThePlayOfEveryMoveIsMovedOnce() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            failsEveryPlay(relay);

            // The speaker takes a Play when the room is owed its music, so it is left playing and can be moved.
            List<Integer> interrupted = run(relay, 4, second -> {
                if (room(relay).owed != null) {
                    relay.rig.sonos.healAll();
                } else if (room(relay).transport == TransportState.PLAYING) {
                    failsEveryPlay(relay);
                }
            });

            assertThat(count(relay, OUT)).isEqualTo(1);
            assertNeverMoreThanInAnyQuarterHour(interrupted, 2);
        }
    }

    @Test
    void aSpeakerThatNeverConnectsIsMovedAndBroughtBackOnce() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.connected = false;
            relay.playsDirectly(1);

            List<Integer> interrupted = run(relay, 4, second -> { });

            assertThat(count(relay, OUT)).isEqualTo(1);
            assertThat(interrupted).hasSize(2);
        }
    }

    @Test
    void aStationThatKeepsGoingSilentInterruptsFourTimesAtMost() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.silence = Duration.ofSeconds(10);
            relay.playsDirectly(1);

            List<Integer> interrupted = run(relay, 6, second -> { });

            assertThat(count(relay, OUT)).isEqualTo(2);
            assertThat(interrupted).hasSize(4);
            assertNeverMoreThanInAnyQuarterHour(interrupted, 2);
        }
    }

    /** Another room learns the station anew, at one address or another, all the time. */
    private static Step relearned(RelayRig relay, boolean alternating) {
        return second -> {
            if (second % 60 == 0 && second > 0) {
                var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
                relay.directory.stale(identity, relay.directory.station(identity).orElseThrow());
                String path = alternating && second % 120 == 0 ? "two" : "one";
                var learned = relay.directory.learn(RelayRig.id(), RelayRig.URI,
                    new StationAddress("https://stream.example.com/" + path));
                relay.directory.judged(identity, learned, Verdict.SUITABLE);
                relay.plays.rooms().all().values().forEach(other -> other.left = null);
            }
        };
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void aStationLearnedAgainByOthersAllTheTimeInterruptsFourTimesAtMost(boolean alternating) throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.playsDirectly(1);
            relay.onNewStation = station -> station.silence = Duration.ofSeconds(10);
            Step others = relearned(relay, alternating);

            List<Integer> interrupted = run(relay, 8, second -> {
                others.at(second);
                relay.stations.forEach(station -> station.silence = Duration.ofSeconds(10));
            });

            assertThat(count(relay, OUT)).isEqualTo(2);
            assertThat(interrupted.size()).isLessThanOrEqualTo(4);
            assertNeverMoreThanInAnyQuarterHour(interrupted, 2);
        }
    }

    @Test
    void aPlayThatStartedThroughTheRelayIsMovedOutTwiceAtMost() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.silence = Duration.ofSeconds(10);
            relay.listed();
            relay.directory.listed(relay.rig.states.catalogue().favourites());
            var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
            relay.directory.judged(identity, relay.directory.learn(RelayRig.id(), RelayRig.URI,
                new StationAddress("https://stream.example.com/one")), Verdict.SUITABLE);
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
            relay.rig.runQueued(1, relay.spec());
            assertThat(relay.rig.sonos.calls()).contains("playFavourite(1,relay)");
            relay.rig.sonos.loadedOf(1, relay.relayUri(), RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, relay.relayUri());

            List<Integer> interrupted = run(relay, 3, second -> { });

            assertThat(count(relay, OUT)).isEqualTo(2);
            assertThat(interrupted).hasSizeLessThanOrEqualTo(5);
        }
    }

    /** Only the room's own note of the station holds it: the station stays suitable and the room may still be moved. */
    @Test
    void aStationTheRelayWouldNotStartIsNotMovedToUntilItIsLearnedAgain() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.verdict = Verdict.SUITABLE;
            relay.listed();
            relay.directory.listed(relay.rig.states.catalogue().favourites());
            var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
            var station = relay.directory.learn(RelayRig.id(), RelayRig.URI,
                new StationAddress("https://stream.example.com/one"));
            relay.directory.judged(identity, station, Verdict.SUITABLE);
            relay.rig.sonos.favouritePlayIs(new CallResult.Ok<>(FavouritePlay.played(RelayRig.URI)));
            relay.rig.sonos.failNext(org.gregochr.home.sonos.device.Step.SET_URI, 1,
                new CallResult.TimedOut<>(org.gregochr.home.sonos.device.Step.SET_URI));
            relay.rig.runQueued(1, relay.spec());
            assertThat(relay.rig.sonos.calls()).contains("playFavourite(1,relay)", "playFavourite(1,direct)");
            relay.rig.sonos.loadedOf(1, RelayRig.URI, RelayRig.TRACK);
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);

            for (int tick = 0; tick < 4; tick++) {
                relay.advance(Duration.ofSeconds(15));
                relay.tick();
            }
            assertThat(count(relay, OUT)).isZero();

            relay.directory.stale(identity, station);
            for (int tick = 0; tick < 4; tick++) {
                relay.advance(Duration.ofSeconds(15));
                relay.tick();
            }
            assertThat(count(relay, OUT)).isEqualTo(1);
        }
    }

    @Test
    void failuresMoreThanAnHourApartStillReachTheCap() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.onNewStation = station -> station.silence = Duration.ofSeconds(10);
            relay.playsDirectly(1);

            var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
            run(relay, 8, second -> {
                if (second % 3_660 == 0) {
                    learnedAnew(relay);
                } else if (RelayRig.URI.equals(relay.rig.sonos.mediaNow(1))) {
                    // Back on its own address: nothing more is learned of the station for the rest of the hour.
                    relay.directory.station(identity)
                        .ifPresent(station -> relay.directory.unsuitable(identity, station));
                }
            });

            assertThat(count(relay, OUT)).isEqualTo(2);
        }
    }

    /** A room that has been moved twice and brought back twice, so that the cap is reached. */
    private static RelayRig capped() throws Exception {
        RelayRig relay = new RelayRig(SonosRig.of(1));
        relay.onNewStation = station -> station.silence = Duration.ofSeconds(10);
        relay.playsDirectly(1);
        run(relay, 1, second -> { });
        assertThat(count(relay, OUT)).isEqualTo(2);
        return relay;
    }

    private static void learnedAnew(RelayRig relay) {
        var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
        var learned = relay.directory.learn(RelayRig.id(), RelayRig.URI,
            new StationAddress("https://stream.example.com/anew"));
        relay.directory.judged(identity, learned, Verdict.SUITABLE);
        room(relay).left = null;
    }

    @Test
    void theCapHoldsHoursLaterAndThroughRelearningAndAResume() throws Exception {
        try (RelayRig relay = capped()) {
            relay.advance(Duration.ofHours(5));
            learnedAnew(relay);
            relay.shows(1, TransportState.PAUSED, RelayRig.URI);
            relay.commands.transport(relay.rig.room(1).path().substring("rooms/".length()),
                TransportSpec.Action.PLAY, "test");
            relay.settle();
            relay.shows(1, TransportState.PLAYING, RelayRig.URI);
            relay.advance(Duration.ofMinutes(1));

            relay.tick();

            assertThat(count(relay, OUT)).isEqualTo(2);
        }
    }

    @Test
    void aNewPlayEndsTheCap() throws Exception {
        try (RelayRig relay = capped()) {
            relay.advance(Duration.ofHours(2));
            relay.shows(1, TransportState.PLAYING, "x-rincon-queue:1");
            var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
            relay.directory.stale(identity, relay.directory.station(identity).orElseThrow());
            relay.playsDirectly(1);
            learnedAnew(relay);
            relay.advance(Duration.ofMinutes(1));

            relay.tick();

            assertThat(room(relay).capped()).isFalse();
            assertThat(relay.loads().stream().filter(load -> load.startsWith("load(1,relay")).count()).isEqualTo(3);
        }
    }

    @Test
    void reachingTheCapIsLoggedOnce() throws Exception {
        try (LogCapture log = new LogCapture(RelayReloads.class); RelayRig relay = capped()) {
            relay.advance(Duration.ofHours(1));
            relay.tick();

            assertThat(log.messages()).filteredOn(line -> line.startsWith("A room is left off the relay"))
                .containsExactly("A room is left off the relay until it is played again room=room_1");
        }
    }

    @Test
    void aWayBackIsStillMadeWhenTheCapIsReached() throws Exception {
        try (RelayRig relay = new RelayRig(SonosRig.of(1))) {
            relay.moved(1);
            room(relay).movedOut();
            assertThat(room(relay).capped()).isTrue();
            relay.stations.getFirst().silence = Duration.ofSeconds(10);
            relay.rig.sonos.clearCalls();

            relay.tick();

            assertThat(relay.loads()).containsExactly(BACK);
        }
    }

    @Test
    void aMoveNotedBeforeTheCapWasReachedIsNotMade() {
        try (RelayScript script = new RelayScript(1)) {
            var relay = script.relay;
            relay.rig.sonos.transportOf(1, TransportState.PLAYING);
            var identity = relay.directory.identity(RelayRig.id(), RelayRig.URI);
            var station = relay.directory.learn(RelayRig.id(), RelayRig.URI,
                new StationAddress("https://stream.example.com/one"));
            relay.directory.judged(identity, station, Verdict.SUITABLE);
            RelayRoom room = script.room(1);
            room.media = RelayRig.URI;
            room.transport = TransportState.PLAYING;
            room.intent = new RelayRoom.Intent(RelayRig.id(), RelayRig.URI, false, true);
            room.pending = new RelayRoom.Pending(identity, () -> true);
            room.movedOut();
            room.movedOut();

            script.learning.movePending();

            assertThat(script.sent).isEmpty();
        }
    }
}
