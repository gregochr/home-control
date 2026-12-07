package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;

/**
 * Play, pause, playpause, next and previous. T for reading, then the coordinator's lock for the whole sequence. A
 * refusal may mean someone regrouped in the Sonos app since the topology was read, so any refusal is followed, still
 * under T, by one direct topology read; if the room's coordinator changed, the command retries once on the new one.
 */
final class TransportRunner {

    private final SonosTransport transport;
    private final HouseholdLocks locks;

    TransportRunner(SonosTransport transport, HouseholdLocks locks) {
        this.transport = transport;
        this.locks = locks;
    }

    Outcome.Executed run(Run run, TransportSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        try (HouseholdLocks.Hold ignored = locks.readTopology(run.lockDeadline())) {
            Optional<Group> group = transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player()));
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            if (unusable.isPresent()) {
                return unusable.get();
            }
            PlayerId coordinator = group.get().coordinator();
            CallResult<Void> first;
            try (HouseholdLocks.Hold held = locks.coordinator(coordinator, run.lockDeadline())) {
                first = sequence(spec.action(), coordinator, run);
            }
            if (first instanceof CallResult.Refused<Void>) {
                return afterRefusal(run, spec, coordinator, first);
            }
            return outcome(first);
        }
    }

    private Outcome.Executed afterRefusal(Run run, TransportSpec spec, PlayerId oldCoordinator,
                                          CallResult<Void> refusal) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        CallResult<Topology> read = transport.readTopology(run.room().player(), run.callDeadline());
        Optional<PlayerId> current = read instanceof CallResult.Ok<Topology> ok
            ? ok.value().groupOf(run.room().player()).map(Group::coordinator) : Optional.empty();
        if (current.isEmpty() || current.get().equals(oldCoordinator)) {
            return outcome(refusal);
        }
        try (HouseholdLocks.Hold held = locks.coordinator(current.get(), run.commandDeadline())) {
            return outcome(sequence(spec.action(), current.get(), run));
        }
    }

    private CallResult<Void> sequence(TransportSpec.Action action, PlayerId coordinator, Run run) {
        return switch (action) {
            case PLAY -> transport.play(coordinator, run.callDeadline());
            case PAUSE -> transport.pause(coordinator, run.callDeadline());
            case NEXT -> transport.next(coordinator, run.callDeadline());
            case PREVIOUS -> transport.previous(coordinator, run.callDeadline());
            case PLAYPAUSE -> transport.transportInfo(coordinator, run.callDeadline()).flatMap(state ->
                isPlaying(state) ? transport.pause(coordinator, run.callDeadline())
                    : transport.play(coordinator, run.callDeadline()));
        };
    }

    private static boolean isPlaying(TransportState state) {
        return state == TransportState.PLAYING || state == TransportState.TRANSITIONING;
    }

    private static Outcome.Executed outcome(CallResult<Void> result) {
        return result instanceof CallResult.Failure<Void> failure ? DeviceOutcomes.failed(failure)
            : new Outcome.Succeeded(false, null);
    }
}
