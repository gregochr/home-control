package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A command that writes volume on the ramp's own room ends the ramp when it is accepted, as it does for a member's
 * (docs/STEP-9.md 2.4): the slot is free at once, and the cancelled outcome names the command.
 */
class VolumeRampOwnRoomTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        for (int room = 1; room <= 2; room++) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private CommandId ramp() {
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        CommandId id = rig.commands.ramp(key, Bodies.json(LINEAR), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> view().isPresent());
        RampPump.advance(rig, 1, 3);
        return id;
    }

    private Optional<RampView> view() {
        return rig.queues.ledger().ramp(rig.room(1));
    }

    private void assertOverriddenAtAcceptanceBy(CommandId ramp, CommandId by, CheckedExecutor.Parked parked)
        throws InterruptedException {
        parked.awaitEntered();
        assertThat(view()).as("the ramp is gone before the command has run").isEmpty();
        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> {
                assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN);
                assertThat(cancelled.by()).isEqualTo(by);
            });
        parked.release();
    }

    @Test
    void aGroupVolumeOnTheRampsOwnRoomEndsItWhenAcceptedAndNamesTheCommand() throws Exception {
        CommandId ramp = ramp();
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());

        CommandId groupVolume = rig.queues.enqueue(rig.room(1), new GroupVolumeSpec(10), SonosRig.CLIENT);

        assertOverriddenAtAcceptanceBy(ramp, groupVolume, parked);
    }

    @Test
    void aPlayThatSetsAVolumeOnTheRampsOwnRoomEndsItWhenAcceptedAndNamesTheCommand() throws Exception {
        CommandId ramp = ramp();
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());

        CommandId play = rig.queues.enqueue(rig.room(1),
            new StreamSpec(StreamUrls.target("http://h.example.com/a", "T"), null, 15), SonosRig.CLIENT);

        assertOverriddenAtAcceptanceBy(ramp, play, parked);
    }

    @Test
    void aPlayThatSetsNoVolumeLeavesTheRampToTheWatch() throws Exception {
        ramp();
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(1).path());

        rig.queues.enqueue(rig.room(1), new StreamSpec(StreamUrls.target("http://h.example.com/a", "T"), null, null),
            SonosRig.CLIENT);
        parked.awaitEntered();

        assertThat(view()).as("a play with no volume writes none").isPresent();
        parked.release();
    }

    @Test
    void aPlayOrPauseThatPausesEndsTheRampAndNamesTheCommand() throws Exception {
        CommandId ramp = ramp();
        rig.sonos.transportOf(1, TransportState.PLAYING);

        CommandId toggle = rig.queues.enqueue(rig.room(1), new TransportSpec(TransportSpec.Action.PLAYPAUSE),
            SonosRig.CLIENT);
        rig.await(toggle);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class, cancelled -> {
            assertThat(cancelled.reason()).isEqualTo(CancelReason.PAUSED);
            assertThat(cancelled.by()).isEqualTo(toggle);
        });
        assertThat(rig.sonos.calls()).contains("pause(1)");
    }

    @Test
    void aPlayOrPauseThatResumesLeavesTheRampToGoOn() throws Exception {
        ramp();
        rig.sonos.transportOf(1, TransportState.PAUSED);

        CommandId toggle = rig.queues.enqueue(rig.room(1), new TransportSpec(TransportSpec.Action.PLAYPAUSE),
            SonosRig.CLIENT);
        rig.await(toggle);

        assertThat(rig.sonos.calls()).contains("play(1)");
        assertThat(view()).as("a fade-in installed while paused goes on").isPresent();
    }

    @Test
    void aPlayOrPauseThatPausesEndsARampOnAnotherRoomThatTracksTheRoomToo() throws Exception {
        CommandId ramp = ramp();
        rig.sonos.transportOf(1, TransportState.PLAYING);

        CommandId toggle = rig.queues.enqueue(rig.room(2), new TransportSpec(TransportSpec.Action.PLAYPAUSE),
            SonosRig.CLIENT);
        rig.await(toggle);

        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class, cancelled -> {
            assertThat(cancelled.reason()).isEqualTo(CancelReason.PAUSED);
            assertThat(cancelled.by()).isEqualTo(toggle);
        });
    }
}
