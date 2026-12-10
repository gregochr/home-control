package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.VolumeValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Setting one room's volume, and stepping it up or down. T for reading, then the volume lock of the room's
 * coordinator, so every volume write in a group is one at a time; the call itself goes to the room's own player.
 * Every volume is capped at the room's cap, and an up never lowers a volume that is already above it. A command that
 * holds its locks and finds that a newer volume command (a play's volume, a group volume) already wrote this room ends
 * as {@code dropped_stale} without writing: it was accepted first, so its intent is the older one.
 *
 * <p>The coordinator, and so V, is read from the topology, which a link thread can change without T when a speaker
 * is regrouped outside this service. So once V is held the room's coordinator is read again: if it is another, the
 * lock held is not the one every other writer of this room takes, and it is released and the whole is tried once more
 * with the new coordinator; a second change ends the command as {@code group-changed} with nothing written (finding
 * B8, docs/H5-REVIEW.md).
 */
final class VolumeRunner {

    private static final Logger LOG = LoggerFactory.getLogger(VolumeRunner.class);
    /** The first try, and one more if the room was regrouped outside while the lock was taken. */
    private static final int LOCK_ATTEMPTS = 2;

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;

    VolumeRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
    }

    /** True if a command accepted after this one already wrote this room's volume. */
    private static boolean stale(Run run) {
        return run.context().ledger().newerApplied(run.room().resource(), SonosKinds.VOLUME, run.command().id());
    }

    /**
     * Runs the body under T for reading and the volume lock of the room's coordinator, which is checked again once it
     * is held (see the class comment). The body runs at most once.
     */
    private Outcome.Executed underRoomVolume(Run run, HouseholdLocks.Body<Outcome.Executed> body)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            Outcome.Executed outcome = null;
            for (int attempt = 0; outcome == null && attempt < LOCK_ATTEMPTS; attempt++) {
                Optional<Group> group = group(run);
                Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
                if (unusable.isPresent()) {
                    return unusable.get();
                }
                PlayerId coordinator = group.get().coordinator();
                outcome = locks.underVolume(coordinator, run.lockDeadline(),
                    () -> stillCoordinatedBy(run, coordinator) ? body.run() : null);
            }
            return outcome == null ? DeviceOutcomes.groupChanged() : outcome;
        });
    }

    /** Whether the room is still in the group of this coordinator, whose volume lock is held. */
    private boolean stillCoordinatedBy(Run run, PlayerId coordinator) {
        return group(run).map(Group::coordinator).filter(coordinator::equals).isPresent();
    }

    Outcome.Executed set(Run run, SetVolumeSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (states.fixedVolume(run.room().player())) {
            return DeviceOutcomes.fixedVolume();
        }
        return underRoomVolume(run, () -> write(run, spec));
    }

    private Outcome.Executed write(Run run, SetVolumeSpec spec) {
        if (stale(run)) {
            return new Outcome.DroppedStale();
        }
        int volume = spec.clamped();
        CallResult<Void> call = transport.setVolume(run.room().player(), volume, run.callDeadline());
        Outcome.Executed result;
        if (call instanceof CallResult.Failure<Void> failure) {
            result = DeviceOutcomes.failed(failure);
        } else {
            if (spec.requested() > spec.cap()) {
                LOG.info("Volume clamped room={} requested={} cap={}", run.room().key(), spec.requested(),
                    spec.cap());
            }
            applied(run);
            result = new Outcome.Succeeded(false, new VolumeValue(volume));
        }
        return result;
    }

    Outcome.Executed step(Run run, VolumeStepSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (states.fixedVolume(run.room().player())) {
            return DeviceOutcomes.fixedVolume();
        }
        return underRoomVolume(run, () -> read(run, spec));
    }

    private Outcome.Executed read(Run run, VolumeStepSpec spec) {
        if (stale(run)) {
            return new Outcome.DroppedStale();
        }
        CallResult<Integer> current = transport.volume(run.room().player(), run.callDeadline());
        return switch (current) {
            case CallResult.Ok<Integer> ok -> apply(run, spec, ok.value());
            case CallResult.Failure<Integer> failure -> DeviceOutcomes.failed(failure);
        };
    }

    private Outcome.Executed apply(Run run, VolumeStepSpec spec, int current) {
        int target = spec.target(current);
        if (target == current) {
            return new Outcome.Succeeded(true, null);
        }
        CallResult<Void> result = transport.setVolume(run.room().player(), target, run.callDeadline());
        if (result instanceof CallResult.Failure<Void> failure) {
            return DeviceOutcomes.failed(failure);
        }
        applied(run);
        return new Outcome.Succeeded(false, new VolumeValue(target));
    }

    /** Notes that this command wrote the room, so an older volume command that reaches it later drops. */
    private static void applied(Run run) {
        run.context().ledger().recordApplied(run.room().resource(), SonosKinds.VOLUME, run.command().id());
    }

    private Optional<Group> group(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
    }
}
