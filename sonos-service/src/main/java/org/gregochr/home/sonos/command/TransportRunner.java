package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;

/**
 * Play, pause, playpause, next and previous. T for reading, then the coordinator's lock for the whole sequence. A
 * refusal may mean someone regrouped in the Sonos app since the topology was read, so any refusal is followed, still
 * under T, by one direct topology read; if the room's coordinator changed, the command retries once on the new one.
 * The call itself, and the check that the room is still on the coordinator once its lock is held (a regroup is
 * published without T), are {@link CoordinatorHold}'s; the retry after a refusal is checked there with a direct read.
 */
final class TransportRunner {

    private final SonosTransport transport;
    private final HouseholdLocks locks;
    private final SonosRamps ramps;
    private final CoordinatorHold hold;
    private final LatePause latePause;

    TransportRunner(SonosTransport transport, HouseholdLocks locks, SonosRamps ramps, CommandCounts counts) {
        this.ramps = ramps;
        this.latePause = new LatePause(counts, transport);
        this.hold = new CoordinatorHold(locks, transport, counts);
        this.transport = transport;
        this.locks = locks;
    }

    /**
     * Runs a transport command that a client sent. A pause, or a play-or-pause that may pause, first ends a ramp on
     * another room that tracks this one; this room's own ramp ends in its queue.
     */
    Outcome.Executed commanded(Run run, TransportSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        if (spec.onRamp(SonosKinds.VOLUME) instanceof RampEffect.Cancel cancel) {
            ramps.cancelCovering(run.context().ledger(), run.room().resource(), run, cancel.reason());
        }
        if (spec.action() == TransportSpec.Action.PAUSE) {
            return latePause.waiting(run, attempt -> run(attempt, spec));
        }
        if (spec.action() != TransportSpec.Action.PLAYPAUSE) {
            return run(run, spec);
        }
        AtomicBoolean paused = new AtomicBoolean();
        Outcome.Executed outcome = run(run, spec, paused);
        if (paused.get() && outcome instanceof Outcome.Succeeded) {
            ramps.cancelAll(run.context().ledger(), run, CancelReason.PAUSED);
        }
        return outcome;
    }

    Outcome.Executed run(Run run, TransportSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return run(run, spec, new AtomicBoolean());
    }

    private Outcome.Executed run(Run run, TransportSpec spec, AtomicBoolean paused) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            Optional<Group> group = transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player()));
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            return unusable.isPresent() ? unusable.get()
                : onCoordinator(run, spec, group.get().coordinator(), paused);
        });
    }

    private Outcome.Executed onCoordinator(Run run, TransportSpec spec, PlayerId coordinator, AtomicBoolean paused)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        CoordinatorHold.Result<CallResult<Void>> held = hold.transport(run, coordinator,
            CoordinatorHold.Source.CACHE, run.lockDeadline(), spec.action(), (as, on, music) -> paused.set(true));
        if (held.failure() != null) {
            return held.failure();
        }
        return held.value() instanceof CallResult.Refused<Void> ? afterRefusal(run, spec, held.sentTo(), held.value(),
            paused) : outcome(held.value());
    }

    /**
     * After a refusal the link's cache cannot be believed, so a direct read finds the room's coordinator, and if it
     * moved the command is sent there once more; with that coordinator's lock held the group is read directly again
     * (never from the cache), and a room that moved again is followed once more before the command ends
     * {@code group-changed}.
     */
    private Outcome.Executed afterRefusal(Run run, TransportSpec spec, PlayerId oldCoordinator,
                                          CallResult<Void> refusal, AtomicBoolean paused) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        CallResult<Topology> read = transport.readTopology(run.room().player(), run.callDeadline());
        Optional<PlayerId> current = read instanceof CallResult.Ok<Topology> ok
            ? ok.value().groupOf(run.room().player()).map(Group::coordinator) : Optional.empty();
        if (current.isEmpty() || current.get().equals(oldCoordinator)) {
            return outcome(refusal);
        }
        CoordinatorHold.Result<CallResult<Void>> retry;
        // The retry chooses afresh.
        paused.set(false);
        try {
            retry = hold.transport(run, current.get(), CoordinatorHold.Source.DIRECT, run.commandDeadline(),
                spec.action(), (as, on, music) -> paused.set(true));
        } catch (HouseholdLocks.LockWaitException e) {
            // Something has been sent already, so this ends the command: it must not be tried again from the start.
            return DeviceOutcomes.lockWait();
        }
        return retry.failure() != null ? retry.failure() : outcome(retry.value());
    }

    private static Outcome.Executed outcome(CallResult<Void> result) {
        return result instanceof CallResult.Failure<Void> failure ? DeviceOutcomes.failed(failure)
            : new Outcome.Succeeded(false, null);
    }
}
