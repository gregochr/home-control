package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.device.TransportState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Supersession is by acceptance sequence, never by the time a command runs (AGENTS.md, the ordering rule). A command
 * that was accepted before a ramp, and so carries an older sequence, can run after the ramp has started (it waited in
 * another room's queue); it must neither cancel that newer ramp nor lose its own write to it. {@code SonosRig.run}
 * runs a command with sequence 0, which is older than every ramp the rig installs; {@code queues.enqueue} gives one
 * accepted after it.
 */
class SonosRampsOrderTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;
    private CommandId ramp;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        for (int room = 1; room <= 2; room++) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
        rig.sonos.report(1, Bodies.transport(TransportState.PLAYING));
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        ramp = rig.commands.ramp(key, Bodies.json(LINEAR), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        RampPump.awaitTracked(rig, 1);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void assertRampUntouched() {
        assertThat(rig.queues.ledger().ramp(rig.room(1))).as("the newer ramp stays installed").isPresent();
        assertThat(rig.queues.status(ramp).orElseThrow().outcome()).as("and is not cancelled")
            .isNull();
    }

    @Test
    void anOlderSetVolumeOnAMemberRunningAfterTheRampStartedDoesNotCancelIt() throws Exception {
        Outcome.Executed outcome = rig.run(2, new SetVolumeSpec(10, 60));

        assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
        assertRampUntouched();
    }

    @Test
    void anOlderPauseOnAMemberDoesNotCancelTheRamp() throws Exception {
        rig.run(2, new TransportSpec(TransportSpec.Action.PAUSE));

        assertRampUntouched();
    }

    @Test
    void anOlderPauseOnTheRampsOwnRoomWithAPlayPauseDoesNotCancelIt() throws Exception {
        rig.run(1, new TransportSpec(TransportSpec.Action.PLAYPAUSE));

        assertRampUntouched();
    }

    @Test
    void aNewerSetVolumeOnAMemberStillCancelsTheRampAndIsNamedInTheOutcome() throws Exception {
        CommandId setVolume = rig.queues.enqueue(rig.room(2), new SetVolumeSpec(10, 60), SonosRig.CLIENT);
        rig.await(setVolume);

        assertThat(rig.await(ramp).outcome()).isEqualTo(new Outcome.Cancelled(CancelReason.OVERRIDDEN, setVolume));
    }

    private Run runOf(int room, long sequence) {
        ResourceId resource = rig.room(room);
        QueuedCommand command = new QueuedCommand(new SetVolumeSpec(10, 60), new CommandId(UUID.randomUUID()),
            resource, rig.clock.instant(), SonosRig.CLIENT, sequence, 0L);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger());
        return Run.of(command, context, rig.states.catalogue().roomOf(FakeIds.player(room)).orElseThrow());
    }

    private long rampSequence() {
        return rig.queues.ledger().sequenceOf(ramp).orElseThrow();
    }

    @Test
    void coveringRampsAreCancelledOnlyByACommandAcceptedAfterThem() throws Exception {
        SonosRamps ramps = new SonosRamps(rig.states);

        ramps.cancelCovering(rig.queues.ledger(), rig.room(2), runOf(2, rampSequence() - 1),
            CancelReason.OVERRIDDEN);
        ramps.cancelCovering(rig.queues.ledger(), rig.room(2), runOf(2, rampSequence()), CancelReason.OVERRIDDEN);
        assertRampUntouched();

        Run newer = runOf(2, rampSequence() + 1);
        ramps.cancelCovering(rig.queues.ledger(), rig.room(2), newer, CancelReason.OVERRIDDEN);
        assertThat(rig.await(ramp).outcome()).isEqualTo(new Outcome.Cancelled(CancelReason.OVERRIDDEN,
            newer.command().id()));
    }

    @Test
    void cancelAllSparesTheOwnRampOfANewerRampToo() throws Exception {
        SonosRamps ramps = new SonosRamps(rig.states);

        ramps.cancelAll(rig.queues.ledger(), runOf(1, rampSequence() - 1), CancelReason.PAUSED);
        assertRampUntouched();

        Run newer = runOf(1, rampSequence() + 1);
        ramps.cancelAll(rig.queues.ledger(), newer, CancelReason.PAUSED);
        assertThat(rig.await(ramp).outcome()).isEqualTo(new Outcome.Cancelled(CancelReason.PAUSED,
            newer.command().id()));
    }
}
