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
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Executes the points of a volume ramp (docs/STEP-9.md 2.3, 2.4, 2.5). A point writes the level the curve has at the
 * moment it is sent, to every room of the group that the ramp tracks, each capped at its own maximum. The locks are
 * the ones a group volume takes: T for reading, the coordinator's volume lock, then each room's own W; nothing else
 * is taken, and no queue lock is taken while a device lock is held except through the ledger, which ranks last.
 *
 * <p><strong>Nothing about the ramp is carried across a lock wait.</strong> The view the point is handed is read
 * before the locks, and the waits for them can take seconds, during which a nudge can rebase the ramp (a new plan, a
 * raised base, a mark), the ramp can be replaced or cancelled, and the clock moves on. So under each room's W the
 * point reads the ramp's current view again and judges and writes from that: the level is the curve's at that moment
 * (a point that ran late writes where the curve is, not where it was planned), and the level and the time it was
 * sampled at are what the point reports as applied.
 *
 * <p>The group is no exception: a regroup is published without T, so the group read under T can be stale after those
 * waits. Under each room's W the point reads the room's group again and writes nothing more if it is not the one its
 * targets were built from, and the end checks it again with the coordinator's lock held, before it commits to the
 * pause. A member of the group with no catalogue key is written too, as a group volume writes it.
 *
 * <p>Under each room's W the point asks whether a command accepted after the ramp's base for that room has written
 * the room since: that is an override and cancels the ramp {@code overridden}, unless a nudge that rebases the ramp
 * has announced itself on the room (a live mark), when the point leaves that room alone and the rebase brings the
 * ramp to the nudge's level. Both are read from the current view. The cancel is made after every lock is released,
 * and not waited for, because it waits for this point.
 *
 * <p>The end writes the target and, for a ramp that pauses at the end, takes the commit point and pauses through the
 * transport runner. An end taken again after the commit point goes straight to the pause.
 */
final class VolumeRampRunner {

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final CoordinatorHold hold;
    private final MemberWrite writes;
    private final long markLifeNanos;
    private final RampStops stops;

    VolumeRampRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks,
                     SonosRampSettings settings) {
        this.markLifeNanos = settings.markLifeNanos();
        this.stops = settings.stops();
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.hold = new CoordinatorHold(locks, transport);
        this.writes = new MemberWrite(locks, transport);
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
     * @param units the level the last room that took one was given, as the curve had it when that call was made
     * @param at the ticker's reading when that level was sampled
     */
    private record Written(int rooms, List<ResourceId> overridden, Outcome.Failed failure, boolean reached,
                           boolean regrouped, double units, long at) {

        static Written nothingSent(Outcome.Failed failure) {
            return new Written(0, List.of(), failure, false, false, 0, 0);
        }

        static Written groupChanged() {
            return new Written(0, List.of(), null, false, true, 0, 0);
        }

        /**
         * Every member of the group has a fixed output, so nothing can be written: the failure a group volume gives
         * there, and the ramp is ended as an outside change (the output setting changed under it).
         */
        static Written allFixed() {
            return new Written(0, List.of(), DeviceOutcomes.fixedVolume(), false, true, 0, 0);
        }

        static Written skipped(List<ResourceId> overridden) {
            return new Written(0, overridden, null, false, false, 0, 0);
        }

        static Written failed(Outcome.Failed failure, boolean reached) {
            return new Written(0, List.of(), failure, reached, false, 0, 0);
        }

        /** The same writes, found after the fact to have been made on a group that has since changed. */
        Written regroupedAfter() {
            return new Written(rooms, overridden, failure, reached, true, units, at);
        }

        static Written wrote(double units, long at) {
            return new Written(1, List.of(), null, true, false, units, at);
        }
    }

    Outcome.Executed point(Run run, RampPoint point) throws InterruptedException, HouseholdLocks.LockWaitException {
        Optional<RampView> found = latest(run, point);
        if (found.isEmpty() || point.fenced() || point.kind() == RampPoint.Kind.HOLD) {
            return new Outcome.Succeeded(false, null);
        }
        return point.kind() == RampPoint.Kind.END ? end(run, point, found.get()) : step(run, point);
    }

    /** The ramp as it is published now, if it is still the one the point belongs to. */
    private static Optional<RampView> latest(Run run, RampPoint point) {
        return run.context().ledger().ramp(run.context().resource())
            .filter(view -> view.id().equals(point.rampId()));
    }

    /** A step: the level is sampled from the curve under each room's W, when its call is about to go out. */
    private Outcome.Executed step(Run run, RampPoint point) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Written written = writeAndCancel(run, point);
        if (written.failure() != null && written.rooms() == 0) {
            return written.failure();
        }
        return written.rooms() == 0 ? new Outcome.Succeeded(false, null) : applied(written.units(), written.at());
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
        settle(run, point, ended.written());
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
        var usable = DeviceOutcomes.usable(
            transport.topology().flatMap(topology -> topology.groupOf(run.room().player())));
        if (!usable.ok()) {
            return new Ended(Written.nothingSent(usable.failure()), usable.failure());
        }
        Group group = usable.group();
        Written written = locks.underVolume(group.coordinator(), run.lockDeadline(), () -> writeAll(run, point,
            group, GroupTarget.of(group, states.published(), states.maxVolume()), false, send));
        long now = run.context().ticker().getAsLong();
        if (written.failure() != null && !written.regrouped()) {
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
        return pause(run, view, units, group, written);
    }

    /**
     * The commit point (already passed by a retried end), then the pause on the room's coordinator; a ramp cancelled
     * meanwhile is not paused, and a pause that is tried again is not made if the room was seen stopped since the
     * first try went out (it landed, or the user has stopped or played the room since, and either way a second pause
     * is not the ramp's to make). Called under T. The wait for the coordinator's lock can outlast the group read and
     * the stop check above, so with the lock held {@link CoordinatorHold#pause} reads the group again, asks the stop
     * check again and only then takes the commit point: a group that has changed is not paused and the ramp ends
     * {@code external-change} (past the commit point, where the cancel is refused, it ends as done), and a room seen
     * stopped meanwhile is left alone. A pause the speaker refuses is not sent anywhere else: the end is tried again, and the next try reads the
     * group afresh and checks it against the rooms the ramp tracks.
     */
    private Ended pause(Run run, RampView view, double units, Group group, Written written)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        boolean retried = view.phase() == RampView.Phase.PAUSING;
        if (retried && stops.seen(view.id())) {
            return new Ended(written, applied(units, run.context().ticker().getAsLong()));
        }
        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, group,
            () -> retried && stops.seen(view.id()),
            () -> retried || run.context().ledger().commitPausing(run.context().resource(), view.id()));
        long now = run.context().ticker().getAsLong();
        if (result.failure() != null) {
            return new Ended(written.regroupedAfter(), retried ? applied(units, now)
                : new Outcome.Succeeded(false, null));
        }
        CoordinatorHold.Paused paused = result.value();
        return switch (paused.skipped()) {
            case STOPPED -> new Ended(written, applied(units, now));
            case COMMIT_REFUSED -> new Ended(written, new Outcome.Succeeded(false, null));
            case NONE -> new Ended(written, paused.call() instanceof CallResult.Failure<Void> failure
                ? DeviceOutcomes.failed(failure) : applied(units, now));
        };
    }

    private static Outcome.Executed applied(double units, long now) {
        return new Outcome.Succeeded(false, new PointApplied(units, null, false, now));
    }

    /** Writes the level, and cancels the ramp {@code overridden} (not waited for) if a room's write was overtaken. */
    private Written writeAndCancel(Run run, RampPoint point) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        Written written = write(run, point);
        settle(run, point, written);
        return written;
    }

    /** What follows the writes of a point, with no lock held: an aim taken back, and the cancels a point calls for. */
    private void settle(Run run, RampPoint point, Written written) {
        CommandLedger ledger = run.context().ledger();
        if (!written.reached()) {
            // Whatever was aimed at as a call went out did not reach a speaker (or none went out): its aim leaves the
            // band at once, and a call that may have reached one keeps it until a call lands.
            ledger.pointRefused(run.context().resource(), point.rampId());
        }
        if (!written.overridden().isEmpty()) {
            ledger.cancelInstalledRamp(run.context().resource(), point.rampId(), CancelReason.OVERRIDDEN);
        }
        if (written.regrouped()) {
            ledger.cancelInstalledRamp(run.context().resource(), point.rampId(), CancelReason.EXTERNAL_CHANGE);
        }
    }

    private Written write(Run run, RampPoint point) throws InterruptedException, HouseholdLocks.LockWaitException {
        return locks.underTopologyRead(run.lockDeadline(), () -> {
            var usable = DeviceOutcomes.usable(
                transport.topology().flatMap(topology -> topology.groupOf(run.room().player())));
            if (!usable.ok()) {
                return Written.nothingSent(usable.failure());
            }
            Group group = usable.group();
            return locks.underVolume(group.coordinator(), run.lockDeadline(),
                () -> writeAll(run, point, group,
                    GroupTarget.of(group, states.published(), states.maxVolume()), true, true));
        });
    }

    /**
     * Writes every member of the group, as a group volume does: the rooms the ramp tracks and a member with no key
     * alike, each capped at its own maximum (the global one for a member with no key). Called with T and the
     * coordinator's V held, so the ramp is read afresh here, after the waits for them, and again under each room's W,
     * where the group is read again too.
     *
     * @param group the group the targets were built from
     * @param sampled true for a step, whose level is the curve's at the moment each call goes out; false for the end,
     *     whose level is the ramp's target
     * @param send false for an end that writes nothing (a ramp that goes nowhere, or an end tried again), which
     *     still checks the group and each tracked room for an override
     */
    private Written writeAll(Run run, RampPoint point, Group group, List<GroupTarget> targets, boolean sampled,
                             boolean send) throws InterruptedException, HouseholdLocks.LockWaitException {
        Optional<RampView> current = latest(run, point);
        if (current.isEmpty()) {
            return Written.nothingSent(null);
        }
        if (!tracked(current.get(), targets)) {
            return Written.groupChanged();
        }
        int rooms = 0;
        int fixed = 0;
        boolean reached = false;
        double units = 0;
        long at = 0;
        List<ResourceId> overridden = new ArrayList<>();
        Outcome.Failed failure = null;
        for (GroupTarget target : targets) {
            if (states.fixedVolume(target.player())) {
                fixed++;
                continue;
            }
            Written one = writeOne(run, point, group, target, sampled, send);
            if (one.regrouped()) {
                return new Written(rooms, overridden, failure, reached, true, units, at);
            }
            rooms += one.rooms();
            reached |= one.reached();
            overridden.addAll(one.overridden());
            failure = failure == null ? one.failure() : failure;
            if (one.rooms() > 0) {
                units = one.units();
                at = one.at();
            }
        }
        if (fixed == targets.size()) {
            return Written.allFixed();
        }
        return new Written(rooms, overridden, failure, reached, false, units, at);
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
     * One member, through {@link MemberWrite}, under its W: skipped if the point was fenced or the ramp has gone, left
     * alone if overridden, not written if the group is no longer the one planned for (a regroup is published without
     * T, so the group read before the waits for V and W can be stale), else written and recorded. Everything the
     * point judges and writes comes from the ramp's view read here, after every lock wait: the room's base and marks (a
     * nudge that took the volume lock while this point waited has rebased the ramp, or announced that it will, and is
     * no override), and the level, sampled now and not when the point was taken. The ramp is told what the call aims
     * at as it is sent, before the speaker can report it (an event may reach the watch before the result is taken),
     * and the aim is told to be taken back by the caller if no call reached a speaker. A member with no key has no
     * queue and no ledger entry, so it has no base and no override to find: it is written at the same level, under its
     * own cap.
     */
    private Written writeOne(Run run, RampPoint point, Group group, GroupTarget target, boolean sampled,
                             boolean send) throws InterruptedException, HouseholdLocks.LockWaitException {
        CommandLedger ledger = run.context().ledger();
        Optional<RampView> latest = latest(run, point);
        if (point.fenced() || latest.isEmpty()) {
            return Written.nothingSent(null);
        }
        RampView view = latest.get();
        Optional<ResourceId> resource = target.resource();
        long now = run.context().ticker().getAsLong();
        double[] level = new double[1];
        MemberWrite.Result result = writes.write(run, Optional.of(group), target, new MemberWrite.Member() {
            @Override
            public boolean stale() {
                return resource.isPresent()
                    && ledger.newerApplied(resource.get(), SonosKinds.VOLUME, view.base(resource.get()));
            }

            @Override
            public int volume() {
                level[0] = sampled ? view.unitsAt(now) : view.plan().toUnits();
                ledger.pointAimed(run.context().resource(), view.id(), level[0]);
                return (int) Math.round(level[0]);
            }

            @Override
            public void written(CallResult<Void> call) {
                if (!(call instanceof CallResult.Failure<Void>)) {
                    resource.ifPresent(room -> ledger.recordApplied(room, SonosKinds.VOLUME, view.base(room)));
                }
            }
        }, send);
        return switch (result.kind()) {
            case REGROUPED -> Written.groupChanged();
            case SKIPPED -> Written.skipped(view.liveMark(resource.orElseThrow(), now, markLifeNanos) ? List.of()
                : List.of(resource.get()));
            case CHECKED -> Written.wrote(sampled ? view.unitsAt(now) : view.plan().toUnits(), now);
            case WROTE -> result.call() instanceof CallResult.Failure<Void> failure
                ? Written.failed(DeviceOutcomes.failed(failure), !DeviceOutcomes.notDelivered(failure))
                : Written.wrote(level[0], now);
        };
    }
}
