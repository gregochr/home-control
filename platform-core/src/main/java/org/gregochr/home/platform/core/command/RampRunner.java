package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Wakes on the scheduler's shared thread and, for each installed ramp that is due, asks its resource's queue to take
 * the next point (STEP-9 2.3, ADR-0033). It never calls a device and never waits for a queue lock: a queue whose lock
 * is busy is tried again at the next wake. Which ramp may issue a point is the service's {@link RampPacer}.
 *
 * <p>It is the only thing that issues points, and the queues only learn of it through the package-private
 * {@link RampLink}. A service that supplies no pacer has no runner, and then a ramp command that starts is failed.
 */
public final class RampRunner {

    private static final Logger LOG = LoggerFactory.getLogger(RampRunner.class);

    /** How soon to look again when a ramp is due but did not get a point, or a queue's lock was busy. */
    static final Duration RETRY = Duration.ofMillis(250);

    /** The longest the runner sleeps with ramps installed, so a missed poke is never more than this late. */
    private static final Duration LONGEST_SLEEP = Duration.ofSeconds(5);

    /** How late a wake may be before the liveness check fails (STEP-9 2.3). */
    private static final long LATE_NANOS = Ticker.nanos(Duration.ofSeconds(30));

    private static final long OFFLINE_LIMIT_NANOS = Ticker.nanos(ActiveRamp.END_GRACE);

    private final CommandQueues queues;
    private final QueueDependencies deps;
    private final RampPacer pacer;
    private final RampWatch watch;
    private final RampLink link;
    private final Map<CommandId, ResourceId> tracked = new ConcurrentHashMap<>();
    private final Object arming = new Object();
    private ScheduledHandle armed;
    private long armedFor;
    private volatile long expectedBy;
    private volatile boolean stopped;

    /**
     * Creates the runner and attaches it to the queues, which must have no runner yet.
     *
     * @param queues the service's queues
     * @param deps the queues' collaborators
     * @param pacer the service's pacing
     * @param watch what a device report means for a ramp
     * @throws IllegalStateException if a runner is already attached to the queues
     */
    public RampRunner(CommandQueues queues, QueueDependencies deps, RampPacer pacer, RampWatch watch) {
        this.queues = Objects.requireNonNull(queues, "queues");
        this.deps = Objects.requireNonNull(deps, "deps");
        this.pacer = Objects.requireNonNull(pacer, "pacer");
        this.watch = Objects.requireNonNull(watch, "watch");
        this.link = queues.rampLink();
        this.expectedBy = deps.ticker().getAsLong();
        link.attach(this);
        deps.liveness().register("ramps", this::liveness);
    }

    int tracking() {
        return tracked.size();
    }

    /** Whether {@link #stop} has been called: a stopped runner issues nothing, and a ramp that starts is abandoned. */
    boolean stopped() {
        return stopped;
    }

    RampWatch watch() {
        return watch;
    }

    /** A ramp has been installed: look at it now. Called after the queue lock is released. */
    void track(ResourceId resource, CommandId rampId) {
        if (stopped) {
            return;
        }
        tracked.put(rampId, resource);
        arm(Duration.ZERO);
    }

    /** A ramp has ended. */
    void forget(CommandId rampId) {
        tracked.remove(rampId);
    }

    /** A point has finished, so the ramp may be due for the next. */
    void poke() {
        if (!stopped && !tracked.isEmpty()) {
            arm(Duration.ZERO);
        }
    }

    /**
     * Stops issuing points and ends every ramp as abandoned, before the queues drain (R20). The flag is set first, so
     * a point cannot be enqueued after it. The queues' locks are waited for within one abort budget between them (the
     * drain's own per-queue patience); a queue whose lock is not had in that time is left to the queues' abort, which
     * settles its ramp.
     */
    public void stop() {
        stopped = true;
        synchronized (arming) {
            if (armed != null) {
                armed.cancel();
                armed = null;
            }
        }
        Deadline budget = queues.abortDeadline();
        for (ResourceQueue queue : queues.allQueues()) {
            try {
                if (!new RampOps(queue).stop(Math.max(0, budget.remainingNanos()))) {
                    LOG.warn("The ramp of {} was left to the shutdown: its queue lock was busy", queue.id().identity());
                }
            } catch (RuntimeException e) {
                LOG.error("The ramp of {} could not be stopped", queue.id().identity(), e);
            }
        }
        tracked.clear();
    }

    /**
     * Schedules a wake, but only ever earlier: a wake already pending for the same time or sooner is kept, so a poke
     * during a pass is never replaced by the later wake that pass asks for.
     */
    private void arm(Duration delay) {
        synchronized (arming) {
            if (stopped) {
                return;
            }
            long dueAt = deps.ticker().getAsLong() + Ticker.nanos(delay);
            if (armed != null && armedFor - dueAt <= 0) {
                return;
            }
            if (armed != null) {
                armed.cancel();
            }
            expectedBy = dueAt;
            armedFor = dueAt;
            armed = deps.scheduler().schedule(this::wake, delay);
        }
    }

    /** The pending wake has fired (or a caller is waking by hand): nothing is pending until something arms. */
    private void fired() {
        synchronized (arming) {
            armed = null;
        }
    }

    private Liveness liveness() {
        long late = deps.ticker().getAsLong() - expectedBy;
        if (stopped || tracked.isEmpty() || late < LATE_NANOS) {
            return Liveness.OK;
        }
        return Liveness.failing("the ramp runner has not woken for " + Duration.ofNanos(late).toSeconds() + " s");
    }

    /** One pass over the ramps, then the next wake. It must not throw: a failure is logged and the pass retried. */
    void wake() {
        wakeFor();
    }

    /**
     * What a pass came to.
     *
     * @param armedFor how long the next wake was armed for
     * @param complete false if the pass left something undone, such as a busy queue lock, so that it armed
     *     {@link #RETRY}: a test that moves time by hand repeats the pass instead of waiting for a retry the clock it
     *     holds would never reach
     */
    record Wake(Duration armedFor, boolean complete) {
    }

    /** Makes the pass of {@link #wake()} and says what it came to. */
    Wake wakeFor() {
        if (stopped) {
            return new Wake(LONGEST_SLEEP, true);
        }
        fired();
        Wake made = new Wake(LONGEST_SLEEP, true);
        try {
            made = pass();
        } catch (RuntimeException e) {
            LOG.error("The ramp runner failed; it will look again", e);
            made = new Wake(RETRY, false);
        } finally {
            arm(made.armedFor());
        }
        return made;
    }

    private Wake pass() {
        long now = deps.ticker().getAsLong();
        List<RampView> due = new ArrayList<>();
        long soonest = Long.MAX_VALUE;
        boolean retry = false;
        for (Map.Entry<CommandId, ResourceId> entry : List.copyOf(tracked.entrySet())) {
            Optional<RampView> ramp = link.view(entry.getValue()).filter(view -> view.id().equals(entry.getKey()));
            if (ramp.isEmpty()) {
                tracked.remove(entry.getKey());
                continue;
            }
            Judgement judged = ended(ramp.get(), now);
            retry |= judged == Judgement.RETRY;
            if (judged == Judgement.LIVE && !ramp.get().pointInFlight()) {
                long untilDue = dueAt(ramp.get(), now) - now;
                if (untilDue <= 0) {
                    due.add(ramp.get());
                } else {
                    soonest = Math.min(soonest, untilDue);
                }
            }
        }
        retry |= !issue(due, now);
        long wait = Math.min(soonest, LONGEST_SLEEP.toNanos());
        return retry ? new Wake(RETRY, false) : new Wake(Duration.ofNanos(wait), true);
    }

    /**
     * When a ramp's next point is due: the pacer's say, or the end for a ramp that goes nowhere (a noop ramp only
     * ever has its end), and never before the spacing an end that did not land must keep.
     */
    private long dueAt(RampView ramp, long now) {
        long due = ramp.noop() ? ramp.endTick() : pacer.nextCall(ramp, now).orElse(ramp.endTick());
        Long notBefore = ramp.retryAfterTick();
        return notBefore != null && notBefore - due > 0 ? notBefore : due;
    }

    /** What the runner made of a ramp's device. */
    private enum Judgement {
        /** The device is there: the ramp may issue. */
        LIVE,
        /** The device is offline or gone: the ramp issues nothing this wake. */
        SKIP,
        /** As {@link #SKIP}, and the ramp could not be ended because its queue's lock was busy: look again soon. */
        RETRY
    }

    /**
     * Ends a ramp whose device is gone, or has been offline past the end and its grace, and says whether the ramp may
     * issue a point now. It never waits for a queue lock.
     */
    private Judgement ended(RampView ramp, long now) {
        ResourceState state = deps.store().get(ramp.resource());
        if (state.reported() instanceof GoneState) {
            return end(ramp, CancelReason.RESOURCE_GONE);
        }
        if (!deps.availability().offline(ramp.resource(), state)) {
            return graceLapsed(ramp, now) ? failEnd(ramp, now) : Judgement.LIVE;
        }
        if (now - ramp.endTick() > OFFLINE_LIMIT_NANOS) {
            return end(ramp, CancelReason.DEVICE_OFFLINE);
        }
        return Judgement.SKIP;
    }

    /** True if an end that did not land has outlived its grace with nothing in flight (the pacer is not asked). */
    private static boolean graceLapsed(RampView ramp, long now) {
        return ramp.retryAfterTick() != null && !ramp.pointInFlight() && now - ramp.endTick() > OFFLINE_LIMIT_NANOS;
    }

    private Judgement failEnd(RampView ramp, long now) {
        boolean done = new RampOps(queues.requireQueue(ramp.resource())).tryFailExpiredEnd(ramp.id(), now);
        return done ? Judgement.SKIP : Judgement.RETRY;
    }

    private Judgement end(RampView ramp, CancelReason reason) {
        boolean done = new RampOps(queues.requireQueue(ramp.resource())).tryEndJudged(ramp.id(), reason);
        return done ? Judgement.SKIP : Judgement.RETRY;
    }

    /**
     * Asks the queues to take a point for each ramp the pacer lets through.
     *
     * @return false if a ramp that was due did not get a point (it was not chosen, or its queue was busy)
     */
    private boolean issue(List<RampView> due, long now) {
        if (due.isEmpty()) {
            return true;
        }
        // A ramp that goes nowhere only ever has its end, which writes nothing: the pacer has no say in it.
        List<RampView> chosen = new ArrayList<>(due.stream().filter(RampView::noop).toList());
        List<RampView> paced = due.stream().filter(ramp -> !ramp.noop()).toList();
        if (!paced.isEmpty()) {
            chosen.addAll(pacer.choose(paced, now));
        }
        boolean all = chosen.size() == due.size();
        for (RampView ramp : chosen) {
            RampPoint.Kind kind = now - ramp.endTick() >= 0 ? RampPoint.Kind.END : RampPoint.Kind.STEP;
            RampPoint point = RampPoint.of(ramp.id(), now, kind);
            boolean queued = new RampOps(queues.requireQueue(ramp.resource())).tryEnqueuePoint(point);
            if (!queued) {
                pacer.declined(ramp);
            }
            all &= queued;
        }
        return all;
    }
}
