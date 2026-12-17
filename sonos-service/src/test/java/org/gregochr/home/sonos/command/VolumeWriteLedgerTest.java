package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.ResourceReads;
import org.gregochr.home.platform.core.command.Sweep;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * What a play's volume and a group volume leave in the ledger, driven through a ledger that stands where a concurrent
 * command would: it can record a newer write at the exact moment between a play's first check of a room and the
 * check it makes under that room's volume-write lock, and it sees every sweep. Commands run straight through the
 * executor under the ids the queues gave them, in a rig with no workers.
 */
class VolumeWriteLedgerTest {

    private static final CommandFamily VOLUME = SonosKinds.VOLUME;

    /** The queues' ledger, which reports every sweep and can run an action when a resource is swept. */
    private static final class SpyLedger implements CommandLedger {

        private final CommandLedger real;
        private final List<ResourceId> swept = new ArrayList<>();
        private Consumer<ResourceId> onSweep = resource -> { };

        SpyLedger(CommandLedger real) {
            this.real = real;
        }

        @Override
        public void recordApplied(ResourceId resource, CommandFamily family, CommandId by) {
            real.recordApplied(resource, family, by);
        }

        @Override
        public boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command) {
            return real.newerApplied(resource, family, command);
        }

        @Override
        public void recordApplied(ResourceId resource, CommandFamily family, long sequence) {
            real.recordApplied(resource, family, sequence);
        }

        @Override
        public boolean newerApplied(ResourceId resource, CommandFamily family, long sequence) {
            return real.newerApplied(resource, family, sequence);
        }

        @Override
        public void clearSettling(ResourceId resource) {
            real.clearSettling(resource);
        }

        @Override
        public void clearSettling(ResourceId resource, Set<CommandFamily> families) {
            real.clearSettling(resource, families);
        }

        @Override
        public Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into) {
            swept.add(resource);
            onSweep.accept(resource);
            return real.supersedeQueued(resource, family, into);
        }

        @Override
        public Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into) {
            return real.runningBefore(resource, family, into);
        }

        @Override
        public CompletableFuture<CommandStatus> await(CommandId id, Duration patience) {
            return real.await(id, patience);
        }

        @Override
        public CompletableFuture<Void> cancelRamp(ResourceId resource, CancelReason reason, CommandId by,
                OptionalLong olderThan) {
            return real.cancelRamp(resource, reason, by, olderThan);
        }

        @Override
        public void markRebase(ResourceId rampResource, CommandId rampId, ResourceId member, CommandId nudge) {
            real.markRebase(rampResource, rampId, member, nudge);
        }

        @Override
        public long appliedSequence(ResourceId resource) {
            return real.appliedSequence(resource);
        }

        @Override
        public CompletableFuture<Void> cancelInstalledRamp(ResourceId resource, CommandId rampId,
                CancelReason reason, CommandId by, OptionalLong olderThan) {
            return real.cancelInstalledRamp(resource, rampId, reason, by, olderThan);
        }

        @Override
        public void clearRebase(ResourceId rampResource, CommandId rampId, CommandId nudge) {
            real.clearRebase(rampResource, rampId, nudge);
        }

        @Override
        public ResourceReads reads(ResourceId resource) {
            return real.reads(resource);
        }

        @Override
        public OptionalLong sequenceOf(CommandId command) {
            return real.sequenceOf(command);
        }

        @Override
        public Optional<RampView> ramp(ResourceId resource) {
            return real.ramp(resource);
        }

        @Override
        public boolean commitPausing(ResourceId resource, CommandId rampId) {
            return real.commitPausing(resource, rampId);
        }
    }

    private static SonosRig rig() {
        SonosRig rig = SonosRig.planning(1, 2, 3);
        rig.sonos.publish(Topologies.groups(2, new int[] {1, 2}, new int[] {3}));
        return rig;
    }

    private static CommandId queue(SonosRig rig, int room, CommandSpec spec) {
        return rig.queues.enqueue(rig.room(room), spec, SonosRig.CLIENT);
    }

    private static Outcome run(SonosRig rig, int room, CommandId id, CommandSpec spec, CommandLedger ledger)
        throws InterruptedException {
        QueuedCommand command = new QueuedCommand(spec, id, rig.room(room), rig.clock.instant(), SonosRig.CLIENT);
        return rig.checks.execute(command, ExecutionContext.of(null, null, rig.room(room), rig.clock,
            rig.time.ticker(), Duration.ofSeconds(30), ledger));
    }

    private static FavouriteSpec play(Integer volume) {
        return new FavouriteSpec("fav_a", "FV:2/1", null, volume);
    }

    private static TransportSpec pause() {
        return new TransportSpec(TransportSpec.Action.PAUSE);
    }

    /**
     * Structural: under T write a newer volume command cannot really interleave between a play's first check and its
     * check under W, since every volume command takes T for reading. The spy ledger stands in for that, to show the
     * check under W is the one that decides.
     */
    @Test
    void aRoomAnotherCommandWroteBetweenAPlaysFirstCheckAndItsCheckUnderTheRoomsLockIsSkipped() throws Exception {
        try (SonosRig rig = rig()) {
            FavouriteSpec spec = play(30);
            CommandId id = queue(rig, 1, spec);
            CommandId newer = queue(rig, 3, pause());
            SpyLedger ledger = new SpyLedger(rig.queues.ledger());
            ledger.onSweep = resource -> {
                if (resource.equals(rig.room(2))) {
                    rig.queues.recordApplied(rig.room(2), VOLUME, newer);
                }
            };

            Outcome outcome = run(rig, 1, id, spec, ledger);

            assertThat(outcome).isInstanceOf(Outcome.Succeeded.class);
            assertThat(ledger.swept).contains(rig.room(2));
            assertThat(rig.sonos.calls()).contains("setVolume(1,30)").doesNotContain("setVolume(2,30)")
                .doesNotContain("refresh(2,RENDERING_CONTROL)");
        }
    }

    @Test
    void aRoomAnotherCommandAlreadyWroteIsSkippedWithoutSweepingItsQueuedCommands() throws Exception {
        try (SonosRig rig = rig()) {
            CommandId queued = rig.commands.setVolume("room_2", Bodies.value(5), SonosRig.CLIENT);
            FavouriteSpec spec = play(30);
            CommandId id = queue(rig, 1, spec);
            CommandId newer = queue(rig, 3, pause());
            rig.queues.recordApplied(rig.room(2), VOLUME, newer);
            SpyLedger ledger = new SpyLedger(rig.queues.ledger());

            run(rig, 1, id, spec, ledger);

            assertThat(ledger.swept).contains(rig.room(1)).doesNotContain(rig.room(2));
            assertThat(rig.outcomeOf(queued)).as("the older set-volume still waits in its queue").isNull();
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,30)");
        }
    }

    @Test
    void aPlaysFailedVolumeWriteIsNotRecordedAsApplied() throws Exception {
        try (SonosRig rig = rig()) {
            CommandId older = queue(rig, 3, pause());
            FavouriteSpec spec = play(30);
            CommandId id = queue(rig, 1, spec);
            rig.sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            Outcome outcome = run(rig, 1, id, spec, rig.queues.ledger());

            assertThat(outcome).isInstanceOf(Outcome.Failed.class);
            assertThat(rig.queues.newerApplied(rig.room(1), VOLUME, older)).isFalse();
        }
    }

    @Test
    void aGroupVolumesFailedMemberWriteIsNotRecordedAsApplied() throws Exception {
        try (SonosRig rig = rig()) {
            CommandId older = queue(rig, 3, pause());
            GroupVolumeSpec spec = new GroupVolumeSpec(40);
            CommandId id = queue(rig, 1, spec);
            rig.sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            Outcome outcome = run(rig, 1, id, spec, rig.queues.ledger());

            assertThat(outcome).isInstanceOf(Outcome.Failed.class);
            assertThat(rig.queues.newerApplied(rig.room(1), VOLUME, older)).isFalse();
            assertThat(rig.queues.newerApplied(rig.room(2), VOLUME, older)).isTrue();
        }
    }
}
