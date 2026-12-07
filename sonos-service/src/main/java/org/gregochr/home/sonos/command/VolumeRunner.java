package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.VolumeValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Setting one room's volume, and stepping it up or down. T for reading, then the volume lock of the room's
 * coordinator, so every volume write in a group is one at a time; the call itself goes to the room's own player.
 * Every volume is capped at the room's cap, and an up never lowers a volume that is already above it.
 */
final class VolumeRunner {

    private static final Logger LOG = LoggerFactory.getLogger(VolumeRunner.class);

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;

    VolumeRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
    }

    Outcome.Executed set(Run run, SetVolumeSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (states.fixedVolume(run.room().player())) {
            return DeviceOutcomes.fixedVolume();
        }
        Outcome.Executed result;
        try (HouseholdLocks.Hold ignored = locks.readTopology(run.lockDeadline())) {
            Optional<Group> group = group(run);
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            result = unusable.isPresent() ? unusable.get() : write(run, spec, group.get().coordinator());
        }
        return result;
    }

    private Outcome.Executed write(Run run, SetVolumeSpec spec, PlayerId coordinator) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Outcome.Executed result;
        try (HouseholdLocks.Hold held = locks.volume(coordinator, run.lockDeadline())) {
            int volume = spec.clamped();
            CallResult<Void> call = transport.setVolume(run.room().player(), volume, run.callDeadline());
            if (call instanceof CallResult.Failure<Void> failure) {
                result = DeviceOutcomes.failed(failure);
            } else {
                if (spec.requested() > spec.cap()) {
                    LOG.info("Volume clamped room={} requested={} cap={}", run.room().key(), spec.requested(),
                        spec.cap());
                }
                result = new Outcome.Succeeded(false, new VolumeValue(volume));
            }
        }
        return result;
    }

    Outcome.Executed step(Run run, VolumeStepSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (states.fixedVolume(run.room().player())) {
            return DeviceOutcomes.fixedVolume();
        }
        Outcome.Executed result;
        try (HouseholdLocks.Hold ignored = locks.readTopology(run.lockDeadline())) {
            Optional<Group> group = group(run);
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            result = unusable.isPresent() ? unusable.get() : read(run, spec, group.get().coordinator());
        }
        return result;
    }

    private Outcome.Executed read(Run run, VolumeStepSpec spec, PlayerId coordinator) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Outcome.Executed result;
        try (HouseholdLocks.Hold held = locks.volume(coordinator, run.lockDeadline())) {
            CallResult<Integer> current = transport.volume(run.room().player(), run.callDeadline());
            result = switch (current) {
                case CallResult.Ok<Integer> ok -> apply(run, spec, ok.value());
                case CallResult.Failure<Integer> failure -> DeviceOutcomes.failed(failure);
            };
        }
        return result;
    }

    private Outcome.Executed apply(Run run, VolumeStepSpec spec, int current) {
        int target = spec.target(current);
        if (target == current) {
            return new Outcome.Succeeded(true, null);
        }
        CallResult<Void> result = transport.setVolume(run.room().player(), target, run.callDeadline());
        return result instanceof CallResult.Failure<Void> failure ? DeviceOutcomes.failed(failure)
            : new Outcome.Succeeded(false, new VolumeValue(target));
    }

    private Optional<Group> group(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
    }
}
