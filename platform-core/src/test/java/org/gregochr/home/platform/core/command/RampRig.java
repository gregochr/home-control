package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.ramp.Scale;
import org.gregochr.home.platform.core.ramp.Stepping;
import org.gregochr.home.platform.core.state.CancelReason;

/**
 * A queue harness with a ramp runner, a test pacer and a test executor: a ramp command starts a ramp over a Hue-like
 * scale, and a point lands at the level the ramp has reached. Time is the manual scheduler's, so a test steps it.
 */
final class RampRig {

    static final Scale GLIDING = new Scale(2.54, 1, 254, 1, 2.54, Stepping.GLIDING, 2);
    static final Scale STEPPED = new Scale(1, 0, 100, 5, 1, Stepping.STEPPED, 0);
    static final String LIGHTING = "lighting";

    final QueueHarness h;
    final RigPacer pacer = new RigPacer();
    final RampRunner runner;
    final List<RampPoint> points = new CopyOnWriteArrayList<>();
    volatile WatchResult watched = WatchResult.NONE;
    volatile RuntimeException watchFailure;
    volatile boolean onPending;
    final List<Object> reportsWatched = new CopyOnWriteArrayList<>();
    final List<Object> reportsPausing = new CopyOnWriteArrayList<>();
    volatile Function<RampPoint, Outcome.Executed> pointBehaviour;
    volatile CommandExecutor rampExecutor;
    volatile CommandExecutor other = (command, context) -> new Outcome.Succeeded(false, null);

    RampRig(String... rooms) {
        this(QueueConfig.DEFAULT, rooms);
    }

    RampRig(java.util.function.LongSupplier shutdownTicker, String... rooms) {
        this(new QueueHarness(QueueConfig.DEFAULT, shutdownTicker, rooms));
    }

    RampRig(QueueConfig config, String... rooms) {
        this(new QueueHarness(config, rooms));
    }

    private RampRig(QueueHarness harness) {
        h = harness;
        pointBehaviour = this::landed;
        h.behaviour = this::execute;
        runner = new RampRunner(h.queues, h.deps, pacer, new RampWatch() {
            @Override
            public WatchResult onReport(Object previous, Object reported, RampView ramp) {
                reportsWatched.add(reported);
                if (watchFailure != null) {
                    throw watchFailure;
                }
                return watched;
            }

            @Override
            public void onPausing(Object previous, Object reported, RampView ramp) {
                reportsPausing.add(reported);
                if (watchFailure != null) {
                    throw watchFailure;
                }
            }
        });
    }

    private Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        if (command.spec() instanceof RampSpec spec) {
            CommandExecutor custom = rampExecutor;
            return custom != null ? custom.execute(command, context)
                : new Outcome.Ongoing(spec.startedBy(context, onPending));
        }
        if (command.spec() instanceof RampPoint point) {
            points.add(point);
            return pointBehaviour.apply(point);
        }
        return other.execute(command, context);
    }

    /** A point lands where the ramp is, at the tick the point runs, and its call ends a second later. */
    Outcome.Executed landed(RampPoint point) {
        long now = h.deps.ticker().getAsLong();
        RampView view = h.queues.ledger().ramp(ramp(point)).orElseThrow();
        return new Outcome.Succeeded(false, new PointApplied(view.unitsAt(now), null, false,
            now + Duration.ofSeconds(1).toNanos()));
    }

    private ResourceId ramp(RampPoint point) {
        return h.queues.allQueues().stream().map(ResourceQueue::id)
            .filter(id -> h.queues.ledger().ramp(id).filter(view -> view.id().equals(point.rampId())).isPresent())
            .findFirst().orElseThrow();
    }

    static RampPlan plan(Scale scale, double from, double to, long durationMs) {
        return RampPlan.ofValues(Curve.LINEAR, scale, from, to, null, null, durationMs);
    }

    RampSpec spec(String key, RampPlan plan) {
        return new RampSpec(key, key + "-body", plan, false, Set.of(), List.of());
    }

    /** Posts a ramp on a room and runs its starter, so it is installed; returns the ramp command's ID. */
    CommandId install(String room, RampSpec spec) {
        CommandId id = h.enqueue(room, spec);
        h.runNext(room);
        return id;
    }

    Optional<RampView> ramp(String room) {
        return h.queues.ledger().ramp(QueueHarness.room(room));
    }

    /** Runs the runner's wake, as the scheduler would, then every queued point of the room. */
    void tick(String room) {
        runner.wake();
        while (h.runNext(room)) {
            // runs each point the wake issued
        }
    }

    void advance(Duration amount) {
        h.scheduler.advance(amount);
    }

    List<CancelReason> cancelReasons(CommandId id) {
        return h.outcome(id) instanceof Outcome.Cancelled cancelled ? List.of(cancelled.reason()) : List.of();
    }
}
