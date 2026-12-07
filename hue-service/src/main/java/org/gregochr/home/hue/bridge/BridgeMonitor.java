package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Everything that keeps the cache and the status current: the event-stream loop, the liveness probe and
 * reconciliation. The probe and reconciliation make bridge calls that can take 10 to 20 s, so the scheduled tick
 * only starts each on a virtual thread (skipping it if the last run is still going) and never holds up the
 * platform's scheduler. {@link #close()} stops all three; step 3b calls it before the command queues drain, since
 * they only feed state.
 */
public final class BridgeMonitor implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeMonitor.class);

    private final EventStreamLoop loop;
    private final Runnable probe;
    private final Runnable reconciler;
    private final BridgeHealth health;
    private final MonitorEnvironment environment;
    private final MonitorSettings settings;
    private final Runnable reconcileTick;
    private final Runnable topologyTick;
    private final List<ScheduledHandle> handles = new ArrayList<>();
    private final Set<Thread> inFlight = ConcurrentHashMap.newKeySet();
    private final Object admission = new Object();
    private volatile Runnable beforeAdmission = () -> { };
    private boolean closed;

    /**
     * Creates the monitor, and registers the loop's liveness check. Nothing runs until {@link #start()}.
     *
     * @param client the bridge client
     * @param cache the cache to keep
     * @param health the status component; it is told every result and can force a reconnect
     * @param settings the loop's settings and the probe and reconciliation periods
     * @param environment the clock, waiter, jitter source, scheduler and liveness registry
     */
    public BridgeMonitor(BridgeClient client, BridgeCache cache, BridgeHealth health, MonitorSettings settings,
            MonitorEnvironment environment) {
        this(client, client, cache, health, settings, environment);
    }

    /** As above, with the probe on its own client (a test gives it a short deadline). */
    BridgeMonitor(BridgeClient client, BridgeClient probeClient, BridgeCache cache, BridgeHealth health,
            MonitorSettings settings, MonitorEnvironment environment) {
        this(client, probeClient, cache, health, settings, environment, new Reconciler(client, cache, health));
    }

    private BridgeMonitor(BridgeClient client, BridgeClient probeClient, BridgeCache cache, BridgeHealth health,
            MonitorSettings settings, MonitorEnvironment environment, Reconciler reconciler) {
        this(client, cache, health, settings, environment, new BridgeProbe(probeClient, health), reconciler,
            reconciler::runTopology);
    }

    /** As above, with the two background tasks given, so a test can supply ones that cannot be interrupted. */
    BridgeMonitor(BridgeClient client, BridgeCache cache, BridgeHealth health, MonitorSettings settings,
            MonitorEnvironment environment, Runnable probe, Runnable reconciler) {
        this(client, cache, health, settings, environment, probe, reconciler, reconciler);
    }

    /** As above, with the wider read a command starts given too. */
    BridgeMonitor(BridgeClient client, BridgeCache cache, BridgeHealth health, MonitorSettings settings,
            MonitorEnvironment environment, Runnable probe, Runnable reconciler, Runnable topology) {
        this.loop = new EventStreamLoop(client, cache, health, settings.stream(), environment);
        this.probe = probe;
        this.reconciler = reconciler;
        this.health = health;
        this.environment = environment;
        this.settings = settings;
        this.reconcileTick = tick("hue-reconcile", reconciler);
        this.topologyTick = tick("hue-reconcile", topology);
    }

    /** Sets what a tick does before it asks to be admitted, so a test can park it there. */
    void beforeAdmission(Runnable hook) {
        this.beforeAdmission = hook;
    }

    EventStreamLoop loop() {
        return loop;
    }

    /**
     * Starts the event-stream loop, and schedules the probe and reconciliation, each first after one period. It
     * does nothing once the monitor has been closed.
     */
    public synchronized void start() {
        synchronized (admission) {
            if (closed) {
                return;
            }
        }
        loop.start();
        handles.add(environment.scheduler().scheduleAtFixedRate(tick("hue-probe", probe), settings.probePeriod(),
            settings.probePeriod()));
        handles.add(environment.scheduler().scheduleAtFixedRate(reconcileTick, settings.reconcilePeriod(),
            settings.reconcilePeriod()));
    }

    /**
     * Starts a reconciliation now, on its own virtual thread, because a command found that the cache holds a
     * resource the bridge no longer has. It reads rooms, zones, devices and lights as well as grouped lights and
     * scenes, so a room or zone deleted with its event lost leaves the cache. It does nothing once the monitor has
     * been closed, and nothing while a reconciliation (of either kind) is already running, so a burst of 404s starts
     * one read.
     */
    public void reconcileNow() {
        topologyTick.run();
    }

    /**
     * Stops everything: later calls to the status listener and later forced reconnects are dropped first, then the
     * schedules are cancelled, the probe and reconciliation in flight are interrupted and awaited, up to the join
     * timeout each, and finally the loop is stopped and its thread awaited.
     */
    @Override
    public synchronized void close() {
        health.close();
        List<Thread> admitted;
        synchronized (admission) {
            closed = true;
            admitted = List.copyOf(inFlight);
        }
        handles.forEach(ScheduledHandle::cancel);
        handles.clear();
        Duration bound = settings.stream().joinTimeout();
        for (Thread running : admitted) {
            running.interrupt();
            if (!join(running, bound)) {
                LOG.warn("A Hue background read did not stop within {}", bound);
            }
        }
        loop.close();
    }

    /** Waits, in real time, for the probe and reconciliation now in flight to finish. For tests. */
    boolean awaitBackground(Duration patience) throws InterruptedException {
        for (Thread running : List.copyOf(inFlight)) {
            if (!running.join(patience)) {
                return false;
            }
        }
        return true;
    }

    private Runnable tick(String name, Runnable task) {
        return () -> {
            beforeAdmission.run();
            synchronized (admission) {
                if (closed || inFlight.stream().anyMatch(running -> running.getName().equals(name))) {
                    return;
                }
                Thread worker = Thread.ofVirtual().name(name).unstarted(() -> {
                    try {
                        task.run();
                    } finally {
                        synchronized (admission) {
                            inFlight.remove(Thread.currentThread());
                        }
                    }
                });
                inFlight.add(worker);
                worker.start();
            }
        };
    }

    /** Waits for a thread, up to the bound. Returns false if it was still running; an interrupt ends the wait. */
    static boolean join(Thread running, Duration bound) {
        try {
            return running.join(bound);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        }
    }
}
