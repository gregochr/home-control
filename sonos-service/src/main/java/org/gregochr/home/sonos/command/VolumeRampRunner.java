package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.PointApplied;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Executes the points of a volume ramp (docs/STEP-9.md 2.4, 2.5). A point writes the level the curve has at the moment
 * it is sent, which is resampled then (a point that ran late writes where the curve is, not where it was planned), to
 * every room of the group that the ramp tracks, each capped at its own maximum. The locks are the ones a group volume
 * takes: T for reading, the coordinator's volume lock, then each room's own W; nothing else is taken, and no queue
 * lock is taken while a device lock is held except through the ledger, which ranks last.
 *
 * <p>Under each room's W the point first asks whether a command accepted after the ramp's base for that room has
 * written the room since: that is an override and cancels the ramp {@code overridden}, unless a nudge that rebases
 * the ramp has announced itself on the room (a live mark), when the point leaves that room alone and the rebase
 * brings the ramp to the nudge's level. The cancel is made after every lock is released, and not waited for, because
 * it waits for this point.
 *
 * <p>The end writes the target and, for a ramp that pauses at the end, takes the commit point and pauses through the
 * transport runner. An end taken again after the commit point goes straight to the pause.
 */
final class VolumeRampRunner {

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final TransportRunner transports;
    private final long markLifeNanos;
    private final RampStops stops;

    VolumeRampRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, TransportRunner transports,
                     SonosRampSettings settings) {
        this.markLifeNanos = settings.markLifeNanos();
        this.stops = settings.stops();
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.transports = transports;
    }

    /**
     * What the writes of one point came to.
     *
     * @param rooms how many rooms took the level
     * @param overridden the rooms a newer command had written
     * @param failure the first failure, or null
     * @param reached true if a call may have reached a speaker (it landed, or it failed in a way that does not say
     *     the speaker did nothing): the point's aim then stays in the ramp's band until a call lands
     * @param regrouped true if the room's group is no longer the rooms the ramp tracks, so nothing was written
     */
    private record Written(int rooms, List<ResourceId> overridden, Outcome.Failed failure, boolean reached,
                           boolean regrouped) {

        Written(int rooms, List<ResourceId> overridden, Outcome.Failed failure, boolean reached) {
            this(rooms, overridden, failure, reached, false);
        }

        static Written nothingSent(Outcome.Failed failure) {
            return new Written(0, List.of(), failure, false);
        }
    }

    Outcome.Executed point(Run run, RampPoint point) throws InterruptedException, HouseholdLocks.LockWaitException {
        Optional<RampView> found = run.context().ledger().ramp(run.context().resource())
            .filter(view -> view.id().equals(point.rampId()));
        if (found.isEmpty() || point.fenced() || point.kind() == RampPoint.Kind.HOLD) {
            return new Outcome.Succeeded(false, null);
        }
        return point.kind() == RampPoint.Kind.END ? end(run, point, found.get()) : step(run, point, found.get());
    }

    private Outcome.Executed step(Run run, RampPoint point, RampView view) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        long now = run.context().ticker().getAsLong();
        double units = view.unitsAt(now);
        Written written = writeAndCancel(run, point, view, units);
        if (written.failure() != null && written.rooms() == 0) {
            return written.failure();
        }
        return written.rooms() == 0 ? new Outcome.Succeeded(false, null) : applied(units, now);
    }

    private Outcome.Executed end(Run run, RampPoint point, RampView view) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        double units = view.plan().toUnits();
        boolean retried = view.phase() == RampView.Phase.PAUSING;
        long now = run.context().ticker().getAsLong();
        if (view.noop() && !view.thenOff() && !retried) {
            return applied(units, now);
        }
        boolean send = !retried && !view.noop();
        Ended ended = locks.underTopologyRead(run.lockDeadline(), () -> endUnderHold(run, point, view, units, send));
        settle(run, view, ended.written());
        return ended.outcome();
    }

    /** What an end came to: what was written, and the outcome the end gives. */
    private record Ended(Written written, Outcome.Executed outcome) {
    }

    /**
     * The end, under one hold of T: the group is read, checked against the rooms the ramp tracks and for an override,
     * and the target written and the pause made on that same group, so the room that is paused is the room that was
     * checked. A ramp whose end is tried again (the pause went unanswered) writes nothing, and a ramp that goes
     * nowhere writes nothing, but both check the group and the override all the same.
     */
    private Ended endUnderHold(Run run, RampPoint point, RampView view, double units, boolean send)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        Optional<Group> group = transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
        Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
        if (unusable.isPresent()) {
            return new Ended(Written.nothingSent(unusable.get()), unusable.get());
        }
        Written written = locks.underVolume(group.get().coordinator(), run.lockDeadline(), () -> writeAll(run, point,
            view, units, GroupTarget.of(group.get(), states.published(), states.maxVolume()), send));
        long now = run.context().ticker().getAsLong();
        if (written.failure() != null) {
            return new Ended(written, written.failure());
        }
        boolean stands = written.overridden().isEmpty() && !written.regrouped() && (!send || written.rooms() > 0);
        if (!stands) {
            // Past the commit point the ramp can no longer be cancelled, so a regroup or an override found by a retried
            // pause ends the ramp as done, with no pause: the cancel the caller makes is refused.
            boolean pastCommit = view.phase() == RampView.Phase.PAUSING;
            return new Ended(written, pastCommit ? applied(units, now) : new Outcome.Succeeded(false, null));
        }
        if (!view.thenOff()) {
            return new Ended(written, applied(units, now));
        }
        return new Ended(written, pause(run, view, units, group.get().coordinator()));
    }

    /**
     * The commit point (already passed by a retried end), then the pause on the room's coordinator; a ramp cancelled
     * meanwhile is not paused, and a pause that is tried again is not made if the room was seen stopped since the
     * first try went out (it landed, or the user has stopped or played the room since, and either way a second pause
     * is not the ramp's to make). Called under T.
     */
    private Outcome.Executed pause(Run run, RampView view, double units, PlayerId coordinator)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        boolean retried = view.phase() == RampView.Phase.PAUSING;
        if (retried && stops.seen(view.id())) {
            return new Outcome.Succeeded(false, new PointApplied(units, null, false, run.context().ticker().getAsLong()));
        }
        if (!retried && !run.context().ledger().commitPausing(run.context().resource(), view.id())) {
            return new Outcome.Succeeded(false, null);
        }
        Outcome.Executed paused = transports.pauseHeld(run, coordinator);
        return paused instanceof Outcome.Failed ? paused
            : new Outcome.Succeeded(false, new PointApplied(units, null, false, run.context().ticker().getAsLong()));
    }

    private static Outcome.Executed applied(double units, long now) {
        return new Outcome.Succeeded(false, new PointApplied(units, null, false, now));
    }

    /** Writes the level, and cancels the ramp {@code overridden} (not waited for) if a room's write was overtaken. */
    private Written writeAndCancel(Run run, RampPoint point, RampView view, double units) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Written written = write(run, point, view, units);
        settle(run, view, written);
        return written;
    }

    /** What follows the writes of a point, with no lock held: an aim taken back, and the cancels a point calls for. */
    private void settle(Run run, RampView view, Written written) {
        CommandLedger ledger = run.context().ledger();
        if (!written.reached()) {
            // Whatever was aimed at as a call went out did not reach a speaker (or none went out): its aim leaves the
            // band at once, and a call that may have reached one keeps it until a call lands.
            ledger.pointRefused(run.context().resource(), view.id());
        }
        if (!written.overridden().isEmpty()) {
            ledger.cancelInstalledRamp(run.context().resource(), view.id(), CancelReason.OVERRIDDEN);
        }
        if (written.regrouped()) {
            ledger.cancelInstalledRamp(run.context().resource(), view.id(), CancelReason.EXTERNAL_CHANGE);
        }
    }

    private Written write(Run run, RampPoint point, RampView view, double units) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            Optional<Group> group = transport.topology()
                .flatMap(topology -> topology.groupOf(run.room().player()));
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            if (unusable.isPresent()) {
                return Written.nothingSent(unusable.get());
            }
            return locks.underVolume(group.get().coordinator(), run.lockDeadline(),
                () -> writeAll(run, point, view, units, GroupTarget.of(group.get(), states.published(),
                    states.maxVolume()), true));
        });
    }

    private Written writeAll(Run run, RampPoint point, RampView view, double units, List<GroupTarget> targets,
                              boolean send) throws InterruptedException, HouseholdLocks.LockWaitException {
        if (!tracked(view, targets)) {
            return new Written(0, List.of(), null, false, true);
        }
        int rooms = 0;
        boolean reached = false;
        List<ResourceId> overridden = new ArrayList<>();
        Outcome.Failed failure = null;
        for (GroupTarget target : targets) {
            Optional<ResourceId> resource = target.resource().filter(view.bases()::containsKey);
            if (resource.isEmpty() || states.fixedVolume(target.player())) {
                continue;
            }
            Written one = locks.underVolumeWrite(target.player(), run.lockDeadline(),
                () -> writeOne(run, point, view, target, resource.get(), units, send));
            rooms += one.rooms();
            reached |= one.reached();
            overridden.addAll(one.overridden());
            failure = failure == null ? one.failure() : failure;
        }
        return new Written(rooms, overridden, failure, reached);
    }

    /**
     * Tells whether the group still holds exactly the rooms the ramp tracks. A room that joined was never read at the
     * start (no applied sequence, no base), and one that left is no longer the ramp's to write, so the ramp does not
     * go on with a different set of rooms: the caller ends it {@code external-change} (docs/STEP-9.md 2.4 says
     * nothing of a regroup, so it is treated as any change made from outside).
     */
    private static boolean tracked(RampView view, List<GroupTarget> targets) {
        Set<ResourceId> current = new HashSet<>();
        targets.forEach(target -> target.resource().ifPresent(current::add));
        return current.equals(view.bases().keySet());
    }

    /**
     * One room, under its W: skipped if the point was fenced, left alone if overridden, else written and recorded. The
     * ramp is told what the call aims at as it is sent, before the speaker can report it (an event may reach the
     * watch before the result is taken), and the aim is told to be taken back by the caller if no call reached a
     * speaker.
     */
    private Written writeOne(Run run, RampPoint point, RampView view, GroupTarget target, ResourceId resource,
                             double units, boolean send) {
        CommandLedger ledger = run.context().ledger();
        long base = view.base(resource);
        if (point.fenced()) {
            return Written.nothingSent(null);
        }
        if (ledger.newerApplied(resource, SonosKinds.VOLUME, base)) {
            long now = run.context().ticker().getAsLong();
            boolean rebasing = view.liveMark(resource, now, markLifeNanos);
            return new Written(0, rebasing ? List.of() : List.of(resource), null, false);
        }
        if (!send) {
            return new Written(1, List.of(), null, true);
        }
        ledger.pointAimed(run.context().resource(), view.id(), units);
        CallResult<Void> call = transport.setVolume(target.player(), Math.min((int) Math.round(units), target.cap()),
            run.callDeadline());
        if (call instanceof CallResult.Failure<Void> failure) {
            return new Written(0, List.of(), DeviceOutcomes.failed(failure), !DeviceOutcomes.notDelivered(failure));
        }
        ledger.recordApplied(resource, SonosKinds.VOLUME, base);
        return new Written(1, List.of(), null, true);
    }
}
