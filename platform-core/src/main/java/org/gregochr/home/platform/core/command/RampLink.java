package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * What the queues of one service know of the ramp runner, which is attached after them and only when the service has
 * a pacer (STEP-9 2.3). Everything it reads of other queues is read from their published views, without a lock.
 */
final class RampLink {

    private static final Logger LOG = LoggerFactory.getLogger(RampLink.class);

    private final CommandQueues queues;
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

    /** True while the runner has any ramp, so a queue skips the scans below when it has none. */
    boolean anyRamp() {
        RampRunner current = runner;
        return current != null && current.tracking() > 0;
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

    /**
     * Notes, on each ramp the resource is a member of, a nudge that will rebase it, before the nudge is accepted so the
     * mark is there however soon it runs.
     *
     * @return the resources of the ramps marked
     */
    List<ResourceId> mark(ResourceId member, CommandSpec spec, CommandId nudge) {
        if (!anyRamp()) {
            return List.of();
        }
        List<ResourceId> marked = new ArrayList<>();
        for (RampView ramp : covering(member)) {
            if (spec.onRamp(ramp.family()) instanceof RampEffect.Rebase) {
                queues.ledger().markRebase(ramp.resource(), member, nudge);
                marked.add(ramp.resource());
            }
        }
        return marked;
    }

    /** Takes back the marks of a nudge that was refused. */
    void unmark(List<ResourceId> marked, CommandId nudge) {
        marked.forEach(resource -> queues.ledger().clearRebase(resource, nudge));
    }

    /** The published ramp that holds a mark for a nudge. */
    Optional<RampView> holding(CommandId nudge) {
        return views().stream().filter(ramp -> ramp.marks().containsKey(nudge)).findFirst();
    }
}
