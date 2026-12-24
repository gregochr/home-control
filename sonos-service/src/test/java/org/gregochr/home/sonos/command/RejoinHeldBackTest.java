package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.RejoinRig.reasons;
import static org.gregochr.home.sonos.command.RejoinRig.FIRST;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.TestSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What holds back a restart after it is decided: shutdown, commands, ramps and the queue (STEP-11 11.3). */
class RejoinHeldBackTest {

    private static final String RELAY_LOAD = "load(2,relay,play)";
    private static final String OWN_LOAD = "load(2,own,play)";

    private static <T> CallResult.Failure<T> unreachable(Step step) {
        return new CallResult.Unreachable<>(Reason.NO_ROUTE, step);
    }

    @Test
    void shutdownBeforeTheDecisionStartsNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rejoin();
            rig.run(2);
            rig.relay.supervisor.giveBack(Duration.ofSeconds(1));

            rig.run(5);

            assertThat(rig.loads()).noneMatch(call -> call.contains("relay"));
            assertThat(rig.writes()).noneMatch(call -> call.startsWith("play("));
        }
    }

    @Test
    void shutdownWhileTheStationIsWaitedForStartsNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.station().onAwaitAudio(() -> {
                try {
                    rig.relay.plays.close(Duration.ofSeconds(1));
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            });
            rig.rejoin();

            rig.run(10);

            assertThat(rig.writes()).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"volume(2),true", "playing(2),false"})
    void shutdownWhileTheSpeakerIsReadSendsNothingMore(String during, boolean audio) throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 55);
            // With no audio from the station the restart is of the room's own address, which no gate holds back.
            rig.station().audio = audio;
            rig.rig().sonos.onCall(call -> {
                if (during.equals(call)) {
                    try {
                        rig.relay.plays.close(Duration.ofSeconds(1));
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
            });
            rig.rejoin();

            rig.run(10);

            assertThat(rig.loads()).isEmpty();
            assertThat(rig.writes()).noneMatch(call -> call.startsWith("play("));
            if (audio) {
                assertThat(rig.writes()).isEmpty();
            }
        }
    }

    @Test
    void aRoomOverItsCapButQuieterThanTheOtherSpeakerIsStillTurnedDownToIt() throws Exception {
        try (RejoinRig rig = new RejoinRig(TestSettings.volumes(3, 60, Map.of("office", 15)))) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 18);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.writes()).containsExactly("setVolume(2,15)", RELAY_LOAD, "play(2)");
        }
    }

    @Test
    void aRestartThatLoadsButCannotPlayOwesTheRoomNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.failAlways(Step.PLAY, FIRST, unreachable(Step.PLAY));
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).isNotEmpty();
            assertThat(rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).owed).isNull();
            assertThat(rig.relay.plays.rooms().of(RejoinRig.id(FIRST)).backingOff()).isFalse();
        }
    }

    @Test
    void aRestartStillQueuedAtShutdownSendsNothing() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.onCall(call -> {
                if ("favourites(2)".equals(call)) {
                    try {
                        rig.relay.plays.close(Duration.ofSeconds(1));
                    } catch (InterruptedException e) {
                        throw new IllegalStateException(e);
                    }
                }
            });
            rig.rejoin();

            rig.run(10);

            assertThat(rig.writes()).isEmpty();
        }
    }

    @Test
    void aRestartWaitingInItsQueueTooLongIsDropped() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 55);
            rig.rig().sonos.onCall(call -> {
                if ("favourites(2)".equals(call)) {
                    rig.advance(Duration.ofSeconds(61));
                }
            });
            rig.rejoin();

            rig.run(5);

            assertThat(rig.writes()).isEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"volume(2)", "playing(2)"})
    void aCommandWhileTheRestartReadsTheSpeakerMeansNothingIsSent(String during) throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.volumeOf(FIRST, 55);
            rig.rig().sonos.onCall(call -> {
                if (during.equals(call)) {
                    rig.relay.counts.accepted(List.of(RejoinRig.id(FIRST)));
                }
            });
            rig.rejoin();

            rig.run(10);

            assertThat(rig.loads()).isEmpty();
            assertThat(rig.writes()).noneMatch(call -> call.startsWith("play("));
            if ("volume(2)".equals(during)) {
                assertThat(rig.writes()).isEmpty();
            }
        }
    }

    @Test
    void aRampAcceptedWhileTheSpeakerIsReadHoldsBackAStationRestartToo() throws Exception {
        try (RejoinRig rig = new RejoinRig(SonosRig.ramping(1)); LogCapture log = new LogCapture()) {
            rig.playsOnTheRelay();
            rig.station().audio = false;
            var ramp = new RampIntake(new RampWindow(rig.rig().clock, Duration.ofHours(1), Duration.ofHours(4)))
                .spec(Bodies.json("{\"rampKey\":\"sleep-1\",\"curve\":\"linear\",\"to\":5,\"durationMs\":600000}"));
            rig.rejoin();
            var accepted = new java.util.concurrent.atomic.AtomicBoolean();
            rig.rig().sonos.onCall(call -> {
                if ("playing(2)".equals(call) && accepted.compareAndSet(false, true)) {
                    rig.rig().queues.enqueue(rig.rig().room(FIRST), ramp, "sleep");
                }
            });

            rig.run(10);

            assertThat(rig.loads()).isEmpty();
            assertThat(reasons(log)).containsExactly("ramp");
        }
    }

    @Test
    void aRoomHoldingAnythingElseThatIsStoppedIsStillStarted() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.loadedOf(FIRST, "x-sonosapi-spotify:track?sid=9", null);
            rig.rig().sonos.transportOf(FIRST, TransportState.NO_MEDIA);
            rig.rejoin();

            rig.run(5);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }

    @Test
    void aRoomStillChangingIsTriedAgain() throws Exception {
        try (RejoinRig rig = new RejoinRig()) {
            rig.playsOnTheRelay();
            rig.rig().sonos.transportOf(FIRST, TransportState.TRANSITIONING);
            rig.rejoin();
            rig.run(4);
            assertThat(rig.writes()).isEmpty();
            rig.rig().sonos.transportOf(FIRST, TransportState.STOPPED);

            rig.run(5);

            assertThat(rig.loads()).containsExactly(RELAY_LOAD);
        }
    }
}
