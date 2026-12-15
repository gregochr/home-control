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
    private static final Duration RETRY = Duration.ofMillis(250);

    /** The longest the runner sleeps with ramps installed, so a missed poke is never more than this late. */
    private static final Duration LONGEST_SLEEP = Duration.ofSeconds(5);

    /** How late a wake may be before the liveness check fails (STEP-9 2.3). */
    private static final long LATE_NANOS = Ticker.nanos(Duration.ofSeconds(30));

    private static final long LOCK_WAIT_NANOS = Ticker.nanos(Duration.ofMillis(50));
    private static final long OFFLINE_LIMIT_NANOS = Ticker.nanos(ActiveRamp.END_GRACE);

    private final CommandQueues queues;
    private final QueueDependencies deps;
    private final RampPacer pacer;
    private final RampWatch watch;
    private final RampLink link;
    private final Map<CommandId, ResourceId> tracked = new ConcurrentHashMap<>();
    private final Object arming = new Object();
    private ScheduledHandle armed;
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

    /**
     * Tells whether {@link #stop} has been called: a stopped runner issues nothing, and a ramp that starts is
     * abandoned.
     *
     * @return true once stopped
     */
    public boolean stopped() {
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
     * a point cannot be enqueued after it. A queue whose lock is not had within a short while is left to the queues'
     * abort, which settles its ramp.
     */
    public void stop() {
        stopped = true;
        synchronized (arming) {
            if (armed != null) {
                armed.cancel();
                armed = null;
            }
        }
        for (ResourceQueue queue : queues.allQueues()) {
            try {
                if (!new RampOps(queue).stop(LOCK_WAIT_NANOS)) {
                    LOG.warn("The ramp of {} was left to the shutdown: its queue lock was busy", queue.id().identity());
                }
            } catch (RuntimeException e) {
                LOG.error("The ramp of {} could not be stopped", queue.id().identity(), e);
            }
        }
        tracked.clear();
    }

    private void arm(Duration delay) {
        synchronized (arming) {
            if (stopped) {
                return;
            }
            if (armed != null) {
                armed.cancel();
            }
            expectedBy = deps.ticker().getAsLong() + Ticker.nanos(delay);
            armed = deps.scheduler().schedule(this::wake, delay);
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
        if (stopped) {
            return;
        }
        Duration next = LONGEST_SLEEP;
        try {
            next = pass();
        } catch (RuntimeException e) {
            LOG.error("The ramp runner failed; it will look again", e);
            next = RETRY;
        } finally {
            arm(next);
        }
    }

    private Duration pass() {
        long now = deps.ticker().getAsLong();
        List<RampView> due = new ArrayList<>();
        long soonest = Long.MAX_VALUE;
        for (Map.Entry<CommandId, ResourceId> entry : List.copyOf(tracked.entrySet())) {
            Optional<RampView> ramp = link.view(entry.getValue()).filter(view -> view.id().equals(entry.getKey()));
            if (ramp.isEmpty()) {
                tracked.remove(entry.getKey());
            } else if (!ramp.get().pointInFlight() && !ended(ramp.get(), now)) {
                long dueAt = pacer.nextCall(ramp.get(), now).orElse(ramp.get().endTick());
                if (dueAt <= now) {
                    due.add(ramp.get());
                } else {
                    soonest = Math.min(soonest, dueAt);
                }
            }
        }
        boolean retry = !issue(due, now);
        long wait = soonest == Long.MAX_VALUE ? LONGEST_SLEEP.toNanos() : Math.max(0, soonest - now);
        return retry ? RETRY : Duration.ofNanos(Math.min(wait, LONGEST_SLEEP.toNanos()));
    }

    /**
     * Cancels a ramp whose device is gone, or has been offline past the end and its grace, and says whether the
     * ramp is not to issue a point now because its device is offline.
     */
    private boolean ended(RampView ramp, long now) {
        ResourceState state = deps.store().get(ramp.resource());
        if (state.reported() instanceof GoneState) {
            cancel(ramp, CancelReason.RESOURCE_GONE);
            return true;
        }
        if (!deps.availability().offline(ramp.resource(), state)) {
            return false;
        }
        if (now - ramp.endTick() > OFFLINE_LIMIT_NANOS) {
            cancel(ramp, CancelReason.DEVICE_OFFLINE);
        }
        return true;
    }

    private void cancel(RampView ramp, CancelReason reason) {
        queues.ledger().cancelRamp(ramp.resource(), reason, null);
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
        List<RampView> chosen = pacer.choose(due, now);
        boolean all = chosen.size() == due.size();
        for (RampView ramp : chosen) {
            RampPoint.Kind kind = now >= ramp.endTick() ? RampPoint.Kind.END : RampPoint.Kind.STEP;
            RampPoint point = RampPoint.of(ramp.id(), now, kind);
            all &= new RampOps(queues.requireQueue(ramp.resource())).tryEnqueuePoint(point);
        }
        return all;
    }
}
