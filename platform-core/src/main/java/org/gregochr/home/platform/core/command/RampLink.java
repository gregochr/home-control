package org.gregochr.home.platform.core.command;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.ResourceId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the queues of one service know of the ramp runner, which is attached after them and only when the service has
 * a pacer (STEP-9 2.3). Everything it reads of other queues is read from their published views, without a queue lock;
 * looking a queue up takes the {@link CommandQueues} monitor, so the edge queue lock, then that monitor, exists and
 * the monitor is never held while a queue lock is taken.
 */
final class RampLink {

    private static final Logger LOG = LoggerFactory.getLogger(RampLink.class);

    private final CommandQueues queues;
    private final AtomicInteger installed = new AtomicInteger();
    private volatile RampRunner runner;

    RampLink(CommandQueues queues) {
        this.queues = queues;
    }

    void attach(RampRunner attached) {
        synchronized (this) {
            if (runner != null) {
                throw new IllegalStateException("A ramp runner is already attached to these queues");
            }
            runner = attached;
        }
    }

    boolean attached() {
        return runner != null;
    }

    boolean stopped() {
        RampRunner current = runner;
        return current != null && current.stopped();
    }

    private final java.util.Set<ResourceId> counted = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Object countLock = new Object();

    /**
     * Claims a ramp slot for a queue that is about to install one, if fewer than {@code max} queues hold a ramp. The
     * check and the claim are one step under a lock that is a leaf (nothing is called while it is held), so two
     * installs on different queues cannot both pass at the last slot. A queue that already holds a ramp always passes:
     * the newcomer replaces it, and so does a ramp on any queue in {@code replaced} (the queues whose ramps this
     * install is about to cancel, and which are never past their commit point: the install refuses a newcomer whose
     * overlap is, since a committed ramp cannot be cancelled), which are not counted against it. Their slots are
     * freed when the cancels land, so for that moment the count may be above {@code max}, and a racing install is
     * refused: it errs towards refusing. The slot is freed by {@link #cleared}, which every end of a ramp already
     * calls.
     */
    boolean admit(ResourceId queue, int max, Collection<ResourceId> replaced) {
        synchronized (countLock) {
            if (counted.contains(queue)) {
                return true;
            }
            if (counted.stream().filter(held -> !replaced.contains(held)).count() >= max) {
                return false;
            }
            installed(queue);
            return true;
        }
    }

    /** A queue has installed a ramp (called under that queue's lock, so it is never late). */
    void installed(ResourceId queue) {
        synchronized (countLock) {
            if (counted.add(queue)) {
                installed.incrementAndGet();
            }
        }
    }

    /** A queue has cleared its ramp slot (called under that queue's lock). */
    void cleared(ResourceId queue) {
        synchronized (countLock) {
            if (counted.remove(queue)) {
                installed.decrementAndGet();
            }
        }
    }

    /** How many queues hold a ramp. */
    int count() {
        return installed.get();
    }

    /** True while any queue holds a ramp, so a queue skips the scans below when none does. */
    boolean anyRamp() {
        return installed.get() > 0;
    }

    void track(ResourceId resource, CommandId rampId) {
        runner.track(resource, rampId);
    }

    void poke() {
        RampRunner current = runner;
        if (current != null) {
            current.poke();
        }
    }

    void forget(CommandId rampId) {
        runner.forget(rampId);
    }

    /**
     * Asks the watch what a report means for a ramp. It is asked only of a ramp that has landed a call and is not at
     * its end, and a watch that throws is logged and taken to have said nothing.
     */
    WatchResult judge(Object previous, Object reported, RampView ramp) {
        if (ramp.phase() == RampView.Phase.PAUSING) {
            tellPausing(previous, reported, ramp);
            return WatchResult.NONE;
        }
        if (!ramp.armed() || ramp.phase().ending()) {
            return WatchResult.NONE;
        }
        try {
            return runner.watch().onReport(previous, reported, ramp);
        } catch (RuntimeException e) {
            LOG.error("The ramp watch failed for {}; the report is ignored", ramp.resource().identity(), e);
            return WatchResult.NONE;
        }
    }

    private void tellPausing(Object previous, Object reported, RampView ramp) {
        try {
            runner.watch().onPausing(previous, reported, ramp);
        } catch (RuntimeException e) {
            LOG.error("The ramp watch failed for {}; the report is ignored", ramp.resource().identity(), e);
        }
    }

    /** The published ramp of a resource, or empty. */
    Optional<RampView> view(ResourceId resource) {
        return queues.queueFor(resource).flatMap(ResourceQueue::ramp);
    }

    /** Every published ramp. */
    List<RampView> views() {
        return queues.allQueues().stream().map(ResourceQueue::ramp).flatMap(Optional::stream).toList();
    }

    /** The published ramps that write the resource without being on it: the ramps it is a member of. */
    List<RampView> covering(ResourceId member) {
        return views().stream()
            .filter(ramp -> !ramp.resource().equals(member) && ramp.bases().containsKey(member)).toList();
    }

    /** The sequence of the newest command a resource has applied, or 0 if it has applied none. */
    long appliedSequence(ResourceId member) {
        return queues.queueFor(member).map(ResourceQueue::appliedSequence).orElse(0L);
    }

    /** The nudges that are queued or running on a resource right now, as its last published view shows them. */
    List<QueuedCommand> pendingOn(ResourceId member) {
        return queues.queueFor(member).map(ResourceQueue::pendingCommands).orElse(List.of());
    }

    /**
     * Notes, on each ramp the resource is a member of, a nudge that is about to run and will rebase it. The worker
     * calls it when it takes the nudge, so the mark is there before the device is written and cannot expire behind
     * a long queue.
     */
    void mark(ResourceId member, CommandSpec spec, CommandId nudge) {
        if (!anyRamp()) {
            return;
        }
        for (RampView ramp : covering(member)) {
            if (spec.onRamp(ramp.family()) instanceof RampEffect.Rebase) {
                queues.ledger().markRebase(ramp.resource(), ramp.id(), member, nudge);
            }
        }
    }

    /** A nudge that succeeded with a value, kept until a ramp that marked it may no longer ask. */
    record SettledNudge(QueuedCommand command, Object applied, long tick, long stamp) {
    }

    private final java.util.concurrent.ConcurrentHashMap<CommandId, SettledNudge> settledNudges =
        new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Notes that a nudge succeeded with a value. It is written under its queue's lock, before that queue publishes, so
     * a reader that no longer finds the nudge queued or running finds this; entries older than the limit are dropped.
     */
    void settled(QueuedCommand command, Object applied, long nowTick, long limitNanos, long stamp) {
        settledNudges.values().removeIf(old -> nowTick - old.tick() > limitNanos);
        settledNudges.put(command.id(), new SettledNudge(command, applied, nowTick, stamp));
    }

    private final AtomicLong settleStamps = new AtomicLong();

    /**
     * The next number of the order in which nudges settle, across all queues; taken under the settling queue's lock,
     * before it publishes. A ramp compares these, not acceptance sequences, to tell which nudge reached its device
     * last.
     */
    long nextSettleStamp() {
        return settleStamps.incrementAndGet();
    }

    /**
     * The nudges that settled with a value on a member after the command with the given sequence applied there, and
     * that move a ramp of the family: those a ramp that installs later may have missed, because they were neither
     * queued when it read the member nor marked when they ran.
     */
    List<CommandId> settledRebasesOn(ResourceId member, long afterSequence, CommandFamily family) {
        return settledNudges.values().stream()
            .filter(settled -> settled.command().resource().equals(member)
                && settled.command().sequence() > afterSequence
                && settled.command().spec().onRamp(family) instanceof RampEffect.Rebase)
            .sorted(java.util.Comparator.comparingLong(SettledNudge::stamp))
            .map(settled -> settled.command().id()).toList();
    }

    /** The result a nudge left, if it succeeded with a value and the entry has not been dropped. */
    Optional<SettledNudge> settledNudge(CommandId nudge) {
        return Optional.ofNullable(settledNudges.get(nudge));
    }

    /**
     * What a ramp does when a nudge it marked is gone: it moves to the level the nudge applied, if it applied one, or
     * gives the mark back. The ramp's queue gates both by the mark, so of the nudge's own follow-up and the install's
     * (both call this) the first acts and the second finds nothing to do. Scoped to the ramp's id.
     */
    void followUp(RampView ramp, ResourceId member, CommandId nudge) {
        SettledNudge settled = settledNudge(nudge).orElse(null);
        try {
            if (settled != null && settled.command().spec().onRamp(ramp.family()) instanceof RampEffect.Rebase rebase) {
                rebaseRamp(ramp.resource(), ramp.id(), member,
                    rebase.unitsOf().applyAsInt(settled.applied()), nudge, settled.stamp());
            } else {
                queues.ledger().clearRebase(ramp.resource(), ramp.id(), nudge);
            }
        } catch (RuntimeException e) {
            LOG.error("The ramp of {} could not follow nudge {}", ramp.resource().identity(), nudge, e);
        }
    }

    /**
     * Moves a ramp to the level a member was left at, if it is still the ramp the caller judged, and drops the mark of
     * the nudge that left it. Package-private on purpose: the stamp is only meaningful when it comes from
     * {@link #nextSettleStamp}, taken when the nudge settled or the report was judged, so no caller outside the queues
     * can pass one. Takes the ramp's queue lock and no other.
     *
     * @param nudge the nudge, or null for a report; a nudge whose mark is gone (it expired) rebases nothing
     */
    void rebaseRamp(ResourceId rampResource, CommandId rampId, ResourceId member, int units, CommandId nudge,
            long settleStamp) {
        OptionalLong sequence = nudge == null ? OptionalLong.empty()
            : queues.sequenceOf(nudge).map(OptionalLong::of).orElse(OptionalLong.empty());
        new RampOps(queues.requireQueue(rampResource)).rebase(rampId, member, units, nudge, sequence, settleStamp);
    }

    /** Fails the ramp a queue has installed, if it is still the one named, as an overlap it could not replace. */
    void giveWay(ResourceId resource, CommandId rampId) {
        new RampOps(queues.requireQueue(resource)).giveWay(rampId);
    }

    /** Marks a nudge on a ramp, if it is still queued or running on its member when the ramp's lock is held. */
    void markIfPending(RampView ramp, ResourceId member, CommandId nudge) {
        new RampOps(queues.requireQueue(ramp.resource())).markIfPending(ramp.id(), member, nudge);
    }

    /** The published ramps that hold a mark for a nudge: a member may be in more than one. */
    List<RampView> holding(CommandId nudge) {
        return views().stream().filter(ramp -> ramp.marks().containsKey(nudge)).toList();
    }
}
