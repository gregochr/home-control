package org.gregochr.home.hue.bridge;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The real client, cache, health, stream loop, probe and reconciliation over an HTTP client, a waiter and a
 * scheduler that the reference model's run owns. The loop's own {@code run} is called on the caller's thread, so
 * that whatever it waits for is the run's to decide.
 */
public final class ModelHueSeams {

    private final BridgeHealth health;
    private final EventStreamLoop loop;
    private final BridgeProbe probe;
    private final Reconciler reconciler;

    public ModelHueSeams(HttpClient network, BridgeStatusListener listener, ManualClock clock, Waiter waiter,
            Scheduler scheduler, RandomGenerator random, int bufferSize, String bridgeId) {
        BridgeClient client = new BridgeClient(new BridgeHttpClients(network, network),
            new BridgeEndpoint(URI.create("https://192.0.2.1"), new AppKey("made-up-key")),
            BridgeTimings.defaults(), new BridgeTime(clock, clock.ticker(), waiter, random),
            new BridgeLimiter(clock.ticker(), waiter, Duration.ZERO, Duration.ZERO));
        BridgeCache cache = new BridgeCache(bridgeId);
        this.health = new BridgeHealth(listener);
        StreamSettings defaults = StreamSettings.defaults();
        this.loop = new EventStreamLoop(client, cache, health, new StreamSettings(bufferSize,
            defaults.backoffInitial(), defaults.backoffMax(), defaults.backoffResetAfter(), defaults.progressSlice(),
            defaults.livenessLimit(), defaults.joinTimeout()),
            new MonitorEnvironment(clock.ticker(), waiter, random, scheduler, new LivenessRegistry()));
        this.probe = new BridgeProbe(client, health);
        this.reconciler = new Reconciler(client, cache, health);
    }

    /** The loop's thread body; it returns once {@link #stop()} has been called. */
    public void run() {
        try {
            Method run = EventStreamLoop.class.getDeclaredMethod("run");
            run.setAccessible(true);
            run.invoke(loop);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException thrown) {
                throw thrown;
            }
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw new IllegalStateException(e);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** How often the stream has been counted lost, told to the listener or not. */
    public long losses() {
        return health.losses();
    }

    /**
     * The first half of saying a loss, as a thread has made it when another publishes before it is delivered: the
     * loss is counted and nothing is told.
     */
    public void countALoss() {
        try {
            Field notices = BridgeHealth.class.getDeclaredField("notices");
            notices.setAccessible(true);
            Method lost = BridgeNotices.class.getDeclaredMethod("lost");
            lost.setAccessible(true);
            lost.invoke(notices.get(health));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    public void stop() {
        loop.close();
    }

    public void probe() {
        probe.run();
    }

    public void reconcile() {
        reconciler.run();
    }

    public void reconcileTopology() {
        reconciler.runTopology();
    }

    /**
     * The locks the loop's own waits are made under: a real wait lets them go, so the harness must too while it
     * stands in for one.
     */
    public List<ReentrantLock> waitLocks() {
        List<ReentrantLock> locks = new ArrayList<>();
        locks.add((ReentrantLock) field(field(loop, "control"), "lock"));
        Object session = field(loop, "session");
        if (session != null) {
            locks.add((ReentrantLock) field(field(session, "buffer"), "lock"));
        }
        return locks;
    }

    private static Object field(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The process is ending: nothing more reaches the listener. */
    public void kill() {
        health.close();
        loop.close();
    }
}
