package org.gregochr.home.platform.core.command;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;

/**
 * Wires {@link CommandQueues} for tests: a manual clock and scheduler, a store, an executor the test scripts, and a
 * projection over reported state that is a {@code Map<String, Object>} of family name to value.
 */
final class QueueHarness {

    /** One executed command, as the executor saw it. */
    record Seen(String command, Object before, Object target, ExecutionContext context) {
    }

    static final ResourceKey HUE = ResourceKey.of("hue");
    static final UUID EPOCH = UUID.fromString("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d");

    final ManualScheduler scheduler = new ManualScheduler();
    final ManualClock clock = scheduler.clock();
    final StateStore store = new StateStore(HUE, clock, scheduler, EPOCH);
    final LivenessRegistry liveness = new LivenessRegistry();
    final Set<ResourceId> offline = ConcurrentHashMap.newKeySet();
    final CopyOnWriteArrayList<Seen> seen = new CopyOnWriteArrayList<>();
    final AtomicLong ids = new AtomicLong();
    volatile CommandExecutor behaviour = (command, context) -> new Outcome.Succeeded(false, null);
    final MapProjection projection = new MapProjection();
    volatile AvailabilityCheck availability = (resource, cached) -> offline.contains(resource);
    final CommandQueues queues;
    final QueueDependencies deps;

    /**
     * Wires the queues on the clock's ticker, which follows the clock until a test calls
     * {@code clock.tickWith(...)} to give it a ticker of its own.
     */
    QueueHarness(QueueConfig config, String... rooms) {
        this(config, System::nanoTime, rooms);
    }

    /**
     * Wires the queues with a time source of their own for the shutdown budgets (the drain, the lock waits of the
     * abort and the joins), which a test moves, or steps, instead of waiting for real.
     */
    QueueHarness(QueueConfig config, LongSupplier shutdownTicker, String... rooms) {
        deps = new QueueDependencies(store, clock, scheduler, (command, context) -> {
            seen.add(new Seen(command.spec().name(), context.before(), context.target(), context));
            return behaviour.execute(command, context);
        }, projection,
            (resource, cached) -> availability.offline(resource, cached), liveness,
            Thread.ofVirtual().factory(), () -> new UUID(0, ids.incrementAndGet()), clock.ticker());
        queues = shutdownTicker == null ? new CommandQueues(deps, config)
            : new CommandQueues(deps, config, shutdownTicker);
        for (String room : rooms) {
            queues.register(room(room));
        }
    }

    /** Wires the queues through the public constructor, whose shutdown budgets run on the system monotonic clock. */
    static QueueHarness onTheSystemTicker(QueueConfig config, String... rooms) {
        return new QueueHarness(config, (LongSupplier) null, rooms);
    }

    QueueHarness(String... rooms) {
        this(QueueConfig.DEFAULT, rooms);
    }

    static ResourceId room(String key) {
        return new ResourceId(HUE, ResourceKind.of("rooms"), ResourceKey.of(key));
    }

    CommandId enqueue(String room, CommandSpec spec) {
        return queues.enqueue(room(room), spec, "test-client");
    }

    /** Runs one command on the calling thread. */
    boolean runNext(String room) {
        return queues.queueFor(room(room)).orElseThrow().runNext();
    }

    void report(String room, Map<String, Object> reported) {
        queues.updateReported(room(room), reported);
    }

    ResourceState state(String room) {
        return store.get(room(room));
    }

    Object desired(String room, String family) {
        Map<String, Object> desired = state(room).desired();
        return desired == null ? null : desired.get(family);
    }

    Outcome outcome(CommandId id) {
        return queues.status(id).orElseThrow().outcome();
    }
}
