package org.gregochr.home.platform.core.command;

import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.state.ReportsOnline;

/**
 * Where a service's device layer sends what it learns: registrations, reported states and occurrences, into the
 * platform's queues and state store. A service holds this and never the queues or the store, so a report cannot skip
 * settling and an occurrence cannot reach a store other than the queues' own.
 *
 * <h2>Contract</h2>
 * <ul>
 *   <li>Each call is synchronous on the caller's thread and returns after its store write: nothing is buffered,
 *       reordered or handed to another thread.</li>
 *   <li>{@link #register} must come first for a resource. {@link #report} and {@link #occurrence} for a resource
 *       that is not registered throw {@link IllegalArgumentException}.</li>
 *   <li>{@link #report} always goes through the resource's queue, so a report that matches a command's settling
 *       value settles it, then the state is stored with the recomputed desired state.</li>
 *   <li><b>Ordering.</b> The store assigns {@code seq} under its own lock. If call A happens before call B, A's event
 *       has the lower {@code seq}, and anything that sees B sees A. Calls that are not ordered are linearised by the
 *       store lock (and, for one resource, by its queue lock first), in no particular order.</li>
 *   <li><b>No lock of its own.</b> The platform adds no lock above its own, so it cannot make the order of several
 *       calls atomic. A service whose calls must keep an order (register, then live states, then the catalogue, then
 *       gone and home, then {@code catalogue-changed}) makes <em>every</em> call under its one publication lock, from
 *       every thread. That is the service's job.</li>
 * </ul>
 *
 * <h2>Lock order</h2>
 * The service's publication lock, then the {@link CommandQueues} monitor, then a queue lock, then the store lock. The
 * platform never holds the monitor while it takes a queue lock. A call takes at most one lock of each level, so a
 * caller holding the publication lock cannot deadlock with the platform. Two paths publish without the caller's lock:
 * {@code clearSettling} and a worker's {@code finish} republish the resource's {@code reported()} state under the
 * queue lock and the store lock only. They are an exemption from the single publication lock: they carry no newer
 * reported state than the store already holds, so they cannot reorder a report. A window in which one republishes just
 * before a caller's later report lands exists today (H2a) and is not widened by this interface.
 *
 * <h2>Startup and shutdown</h2>
 * The queues are resolved lazily, on the first call, not at construction (they are built from an executor that needs
 * the service's assembler, which needs this). The supplier must answer the same queues each time, because the answer
 * is kept; concurrent first calls may each call it. A call made while the queues are still being created fails as it
 * would have before. After shutdown has begun, {@link #register} throws {@link IllegalStateException}.
 */
public interface DeviceReports {

    /**
     * Registers a resource, once, before anything is reported for it. It seeds the resource in the store so it
     * appears in snapshots, and sends its first-appearance event.
     *
     * @param resource the resource
     * @throws IllegalStateException if it is already registered, or shutdown has begun
     * @throws NullPointerException if the resource is null
     */
    void register(ResourceId resource);

    /**
     * Reports a resource's new state: settles what it matches and stores it.
     *
     * @param resource the resource, registered
     * @param reported its state
     * @throws IllegalArgumentException if the resource is not registered
     * @throws NullPointerException if an argument is null
     */
    void report(ResourceId resource, ReportsOnline reported);

    /**
     * Publishes an occurrence, such as {@code catalogue-changed}, through the queues' own state store.
     *
     * @param resource the resource it concerns
     * @param data the event's data
     * @throws IllegalArgumentException if the resource is not registered
     * @throws NullPointerException if an argument is null
     */
    void occurrence(ResourceId resource, Object data);

    /**
     * Builds the platform's implementation. The supplier is not called here: it is called on the first use and its
     * answer is kept, so it must answer the same queues each time.
     *
     * @param queues the service's queues
     * @return the reports
     */
    static DeviceReports of(Supplier<CommandQueues> queues) {
        return new QueueReports(queues);
    }
}
