package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.gregochr.home.platform.core.testing.Eventually;
import org.junit.jupiter.api.Test;

/**
 * A volume ramp on real queues with manual time (docs/STEP-9.md 2.4, 2.5): the points write the room and the
 * members of its group, and a stop, a pause, a set volume on a member or a stream change ends it, while a nudge only
 * moves it.
 */
class VolumeRampTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aRampWritesTheRoomAndEveryMemberAlongTheCurveAndEndsOnTheTarget() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);

        advance(10);
        until(() -> rig.sonos.volumeNow(1) <= 30 && rig.sonos.volumeNow(2) <= 30);
        assertThat(rig.sonos.volumeNow(1)).isBetween(28, 32);
        assertThat(rig.sonos.volumeNow(2)).isEqualTo(rig.sonos.volumeNow(1));

        advance(11);
        Outcome outcome = rig.await(ramp).outcome();

        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        assertThat(rig.sonos.volumeNow(1)).isEqualTo(20);
        assertThat(rig.sonos.volumeNow(2)).isEqualTo(20);
    }

    @Test
    void aRampThatPausesAtTheEndPausesTheRoomAndIsNotCancelledByItsOwnPause() throws Exception {
        rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
        CommandId ramp = post(1, """
            {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000,"thenOff":true}""");
        installed(1);
        advance(5);

        advance(16);
        Outcome.Succeeded outcome = (Outcome.Succeeded) rig.await(ramp).outcome();

        assertThat(outcome).isNotNull();
        assertThat(rig.sonos.calls()).anyMatch(call -> call.startsWith("pause("));
    }

    @Test
    void aSetVolumeOnAMemberEndsTheRampOverridden() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);

        rig.runQueued(2, new SetVolumeSpec(10, 60));

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN));
    }

    @Test
    void theCommandThatOverridesAMemberIsNamedInTheCancelledOutcome() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);

        CommandId setVolume = rig.queues.enqueue(rig.room(2), new SetVolumeSpec(10, 60), SonosRig.CLIENT);
        rig.await(setVolume);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class, cancelled -> {
            assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN);
            assertThat(cancelled.by()).isEqualTo(setVolume);
        });
    }

    @Test
    void thePauseThatStopsTheRampOnAMemberIsNamedInTheCancelledOutcome() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);

        CommandId pause = rig.queues.enqueue(rig.room(2), new TransportSpec(TransportSpec.Action.PAUSE),
            SonosRig.CLIENT);
        rig.await(pause);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.by()).isEqualTo(pause));
    }

    @Test
    void aPauseOnAMemberEndsTheRampPaused() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);

        rig.runQueued(2, new TransportSpec(TransportSpec.Action.PAUSE));

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.PAUSED));
    }

    @Test
    void aPauseOnTheRoomItselfEndsTheRampPaused() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);

        rig.runQueued(1, new TransportSpec(TransportSpec.Action.PAUSE));

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.PAUSED));
    }

    @Test
    void aVolumeStepOnTheRoomDoesNotEndTheRamp() throws Exception {
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);

        rig.runQueued(1, new VolumeStepSpec(VolumeStepSpec.Direction.UP, 1, 3, 60));

        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
        assertThat(rig.queues.ledger().ramp(rig.room(1))).isPresent();
    }

    @Test
    void aStopAfterPlayingEndsTheRampPausedWhateverItStopsTo() throws Exception {
        rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);
        until(() -> rig.queues.ledger().ramp(rig.room(1)).filter(view -> view.armed()).isPresent());

        rig.sonos.report(1, Bodies.transport(TransportState.STOPPED));

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.PAUSED));
    }

    @Test
    void aRampInstalledWhileTransitioningThenStoppedThenPlayingGoesOn() throws Exception {
        rig.sonos.report(1, Bodies.transport(TransportState.TRANSITIONING));
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);
        until(() -> rig.queues.ledger().ramp(rig.room(1)).filter(view -> view.armed()).isPresent());

        rig.sonos.report(1, Bodies.transport(TransportState.STOPPED));
        rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));

        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
        assertThat(rig.queues.ledger().ramp(rig.room(1))).isPresent();
    }

    @Test
    void aStreamChangedWhilePlayingEndsTheRampEvenThoughTheSourceIsTheSame() throws Exception {
        rig.sonos.report(1, playing("x-sonosapi-stream:s1?sid=1"));
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);
        until(() -> rig.queues.ledger().ramp(rig.room(1)).filter(view -> view.armed()).isPresent());

        rig.sonos.report(1, playing("x-sonosapi-stream:s2?sid=1"));

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.PAUSED));
    }

    @Test
    void aTrackChangeOnTheSameStreamDoesNotEndTheRamp() throws Exception {
        rig.sonos.report(1, playing("x-sonosapi-stream:s1?sid=1&flags=8"));
        CommandId ramp = post(1, LINEAR);
        installed(1);
        advance(3);
        until(() -> rig.queues.ledger().ramp(rig.room(1)).filter(view -> view.armed()).isPresent());

        rig.sonos.report(1, playing("x-sonosapi-stream:s1?sid=1&flags=40"));

        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isNull();
    }

    @Test
    void aRoomWhoseVolumeIsFixedRefusesARamp() throws Exception {
        rig.sonos.report(1, Bodies.fixed(true));

        CommandId ramp = post(1, LINEAR);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Failed.class,
            failed -> assertThat(failed.problem().extensions()).containsEntry("reason", "fixed-volume"));
    }

    @Test
    void aRampWithNoFromAndNoKnownVolumeFailsAsUnknown() throws Exception {
        rig.close();
        rig = SonosRig.ramping(1, 2);

        CommandId ramp = post(1, """
            {"rampKey":"sleep-1","curve":"linear","to":20,"durationMs":20000}""");

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Failed.class,
            failed -> assertThat(failed.problem().extensions()).containsEntry("reason", "volume-unknown"));
    }

    /** Moves manual time a second at a time, letting each point that falls due finish before the next second. */
    private void advance(int seconds) throws InterruptedException {
        RampPump.advance(rig, 1, seconds);
    }

    private static PlayerReport playing(String uri) {
        return new PlayerReport(TransportState.PLAYING, uri, SourceKind.RADIO, null, null, null, TrackState.ABSENT,
            null, null, null);
    }

    private CommandId post(int room, String body) {
        String key = rig.states.catalogue().roomOf(FakeIds.player(room)).orElseThrow().key().value();
        return rig.commands.ramp(key, Bodies.json(body), SonosRig.CLIENT);
    }

    /** Waits for the ramp command's starter to have installed the ramp on the room. */
    private void installed(int room) throws InterruptedException {
        ResourceId resource = rig.room(room);
        until(() -> rig.queues.ledger().ramp(resource).isPresent());
    }

    /** Waits, for at most the test patience, for work that the queue workers do on their own threads. */
    private void until(BooleanSupplier condition) {
        Eventually.await("the ramp to reach the state", condition);
    }
}
