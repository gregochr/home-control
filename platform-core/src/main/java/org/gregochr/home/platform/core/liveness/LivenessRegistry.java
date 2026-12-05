package org.gregochr.home.platform.core.liveness;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The named liveness checks of one process: queue workers, event loops, listeners. Each check is a
 * {@link Supplier} that is <em>computed</em>, never pinged: it reads state the owner already keeps (a thread is
 * alive, a command has run for less than its limit) and returns at once. Device reachability is not liveness: an
 * unplugged speaker never makes the process unhealthy.
 */
public final class LivenessRegistry {

    private static final Logger LOG = LoggerFactory.getLogger(LivenessRegistry.class);

    private final Map<String, Supplier<Liveness>> checks = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<LivenessListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicBoolean lastHealthy = new AtomicBoolean(true);

    /**
     * Adds a check.
     *
     * @param name the check's unique name
     * @param check computes the check's result; it must be quick and must not block
     * @throws IllegalArgumentException if a check with that name exists
     */
    public void register(String name, Supplier<Liveness> check) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(check, "check");
        if (checks.putIfAbsent(name, check) != null) {
            throw new IllegalArgumentException("Liveness check '" + name + "' is already registered");
        }
    }

    /**
     * Adds a listener for changes of the overall health.
     *
     * @param listener the listener
     */
    public void addListener(LivenessListener listener) {
        listeners.add(Objects.requireNonNull(listener, "listener"));
    }

    /**
     * Runs every check once and, if the overall health changed since the last evaluation, tells the listeners.
     * Overall health starts out healthy. A check that throws counts as failing, and the report carries only the
     * exception's class, never its message.
     *
     * @return the result of every check
     */
    public LivenessReport evaluate() {
        Map<String, Liveness> results = new TreeMap<>();
        checks.forEach((name, check) -> results.put(name, run(name, check)));
        LivenessReport report = new LivenessReport(results);
        if (lastHealthy.getAndSet(report.healthy()) != report.healthy()) {
            for (LivenessListener listener : listeners) {
                try {
                    listener.livenessChanged(report);
                } catch (RuntimeException e) {
                    LOG.warn("A liveness listener threw", e);
                }
            }
        }
        return report;
    }

    private static Liveness run(String name, Supplier<Liveness> check) {
        try {
            return Objects.requireNonNull(check.get(), "check result");
        } catch (RuntimeException e) {
            LOG.warn("Liveness check '{}' threw", name, e);
            return Liveness.failing("check threw " + e.getClass().getSimpleName());
        }
    }
}
