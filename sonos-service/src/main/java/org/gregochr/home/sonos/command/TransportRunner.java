package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.room.SonosKinds;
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
 * The group is read before the wait for the coordinator's lock and again once it is held ({@link CoordinatorHold}),
 * since a regroup is published without T. The retry after a refusal follows a fresh direct read taken just before its
 * own wait and is not checked again: a refusal it gets is returned.
 */
final class TransportRunner {

    private final SonosTransport transport;
    private final HouseholdLocks locks;
    private final SonosRamps ramps;

    TransportRunner(SonosTransport transport, HouseholdLocks locks, SonosRamps ramps) {
        this.ramps = ramps;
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

    /**
     * What a pause under the lock held by a ramp's end came to.
     *
     * @param outcome the speaker's answer, or null if nothing was paused (the group changed, or the ramp was
     *     cancelled before the commit point)
     * @param regrouped true if nothing was paused because the group is no longer the one the end checked
     */
    record HeldPause(Outcome.Executed outcome, boolean regrouped) {
    }

    /**
     * A pause on a coordinator, for a caller that already holds T for reading and has read the group: a ramp's end
     * checks the group and pauses under the one hold, so the group it checked is the group it pauses. The lock wait
     * for the coordinator can outlast that read (a regroup is published without T), so once the lock is held the
     * group is read again, and a group that is no longer the one the end checked is not paused ({@code regrouped}).
     * {@code commit} is asked last, with the lock held and the group confirmed, and a refusal means the ramp was
     * cancelled meanwhile: nothing is paused. A refusal from the speaker is returned as it is and never followed to
     * another coordinator, as a command's own pause is ({@code afterRefusal}): the ramp's end is tried again, and each
     * try reads the group and checks it against the rooms the ramp tracks, so a room regrouped in the Sonos app is not
     * paused as another group's coordinator.
     */
    HeldPause pauseHeld(Run run, Group group, BooleanSupplier commit) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        PlayerId coordinator = group.coordinator();
        return locks.underCoordinator(coordinator, run.lockDeadline(), () -> {
            Optional<Group> now = transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
            if (!DeviceOutcomes.sameGroup(group, now)) {
                return new HeldPause(null, true);
            }
            if (!commit.getAsBoolean()) {
                return new HeldPause(null, false);
            }
            return new HeldPause(outcome(transport.pause(coordinator, run.callDeadline())), false);
        });
    }

    private Outcome.Executed onCoordinator(Run run, TransportSpec spec, PlayerId coordinator, AtomicBoolean paused)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        AtomicReference<PlayerId> used = new AtomicReference<>(coordinator);
        Optional<CallResult<Void>> held = CoordinatorHold.under(locks, transport, run, coordinator,
            run.lockDeadline(), on -> {
                used.set(on);
                return sequence(spec.action(), on, run, paused);
            });
        if (held.isEmpty()) {
            return DeviceOutcomes.groupChanged();
        }
        CallResult<Void> first = held.get();
        return first instanceof CallResult.Refused<Void> ? afterRefusal(run, spec, used.get(), first, paused)
            : outcome(first);
    }

    private Outcome.Executed afterRefusal(Run run, TransportSpec spec, PlayerId oldCoordinator,
                                          CallResult<Void> refusal, AtomicBoolean paused) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        CallResult<Topology> read = transport.readTopology(run.room().player(), run.callDeadline());
        Optional<PlayerId> current = read instanceof CallResult.Ok<Topology> ok
            ? ok.value().groupOf(run.room().player()).map(Group::coordinator) : Optional.empty();
        if (current.isEmpty() || current.get().equals(oldCoordinator)) {
            return outcome(refusal);
        }
        return outcome(locks.underCoordinator(current.get(), run.commandDeadline(),
            () -> sequence(spec.action(), current.get(), run, paused)));
    }

    private CallResult<Void> sequence(TransportSpec.Action action, PlayerId coordinator, Run run,
                                      AtomicBoolean paused) {
        return switch (action) {
            case PLAY -> transport.play(coordinator, run.callDeadline());
            case PAUSE -> transport.pause(coordinator, run.callDeadline());
            case NEXT -> transport.next(coordinator, run.callDeadline());
            case PREVIOUS -> transport.previous(coordinator, run.callDeadline());
            case PLAYPAUSE -> transport.transportInfo(coordinator, run.callDeadline()).flatMap(state -> {
                paused.set(isPlaying(state));
                return paused.get() ? transport.pause(coordinator, run.callDeadline())
                    : transport.play(coordinator, run.callDeadline());
            });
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
