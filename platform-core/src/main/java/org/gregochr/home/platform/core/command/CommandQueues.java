package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Every resource's command queue for one service, and the entry point for commands.
 *
 * <p>Queues are registered with {@link #register}, before {@link #start()} or after it (discovery adds rooms and
 * scenes later); none is ever created by an enqueue, and none is ever removed. Enqueue
 * validates, plans and returns the command's ID, and never touches a device: workers run the commands later, one at
 * a time per resource, in order.
 */
public final class CommandQueues {

    /** How long shutdown lets the queues drain before it drops what is left. */
    public static final Duration DEFAULT_DRAIN = Duration.ofSeconds(8);

    /** The one budget, shared by all workers, that shutdown spends joining them. */
    public static final Duration JOIN_BUDGET = Duration.ofSeconds(2);

    /**
     * The one budget, shared by every queue, for taking the queue locks to drop what is left at shutdown. A lock that
     * cannot be had in that time is stuck for ever: its queue is logged and its commands settled without it.
     */
    public static final Duration ABORT_BUDGET = Duration.ofSeconds(1);

    private static final Logger LOG = LoggerFactory.getLogger(CommandQueues.class);
    private static final long DRAIN_SLICE_NANOS = 50_000_000L;
    private static final long JOIN_SLICE_NANOS = 1_000_000L;
    private static final String UNKNOWN_CLIENT = "unknown";

    private final QueueDependencies deps;
    private final QueueConfig config;
    private final Map<ResourceId, ResourceQueue> queues = new LinkedHashMap<>();
    private final OutcomeStore outcomes;
    private final AppliedLog applied = new AppliedLog();
    private final LongSupplier nanoTime;
    private final AtomicLong sequence = new AtomicLong();
    private final RampLink ramps = new RampLink(this);
    private volatile boolean accepting = true;
    private volatile boolean started;
    private final List<ResourceId> abandoned = new ArrayList<>();

    /**
     * Creates the queues for a service, with the default timings.
     *
     * @param deps the service's collaborators
     */
    public CommandQueues(QueueDependencies deps) {
        this(deps, QueueConfig.DEFAULT);
    }

    /**
     * Creates the queues for a service.
     *
     * @param deps the service's collaborators
     * @param config the timings
     */
    public CommandQueues(QueueDependencies deps, QueueConfig config) {
        this(deps, config, Ticker.system());
    }

    /**
     * Tests control every shutdown budget (the drain, the lock waits of the abort and the joins) through the time
     * source. The public constructors give it the real monotonic source and not {@code deps.ticker()}: shutdown
     * budgets are real waits and always run on the system monotonic source, and a ticker that a test freezes would
     * never end them.
     */
    CommandQueues(QueueDependencies deps, QueueConfig config, LongSupplier nanoTime) {
        this.nanoTime = Objects.requireNonNull(nanoTime, "nanoTime");
        this.deps = Objects.requireNonNull(deps, "deps");
        this.config = Objects.requireNonNull(config, "config");
        this.outcomes = new OutcomeStore(deps.ticker(), deps.scheduler(), this::live, this::installed);
    }

    /**
     * Registers a resource: creates its queue, seeds its state in the store so it appears in snapshots before any
     * report, and registers its liveness checks. After {@link #start()} the queue's worker starts at once. There is
     * no deregistration: a resource that vanishes stays registered.
     *
     * @param resource the resource
     * @throws IllegalStateException if the resource is registered, or shutdown has begun
     */
    public synchronized void register(ResourceId resource) {
        if (!accepting) {
            throw new IllegalStateException("Resources are not registered during or after shutdown: " + resource);
        }
        if (queues.containsKey(resource)) {
            throw new IllegalStateException("Resource already registered: " + resource);
        }
        ResourceQueue queue = new ResourceQueue(resource, deps, outcomes, config,
            new QueueLinks(sequence::incrementAndGet, ledger(), ramps));
        Thread worker = started ? deps.threads().newThread(new QueueWorker(queue)) : null;
        deps.store().update(resource, state -> state);
        QueueLiveness.register(deps.liveness(), queue, deps.ticker(), config);
        if (worker != null) {
            queue.start(worker);
        }
        queues.put(resource, queue);
    }

    /** Starts one worker per registered queue, on threads from the {@code ThreadFactory} seam. */
    public synchronized void start() {
        if (started) {
            throw new IllegalStateException("The queues are already started");
        }
        started = true;
        queues.values().forEach(queue -> queue.start(deps.threads().newThread(new QueueWorker(queue))));
    }

    /**
     * Accepts a command: validates it, plans it into the resource's queue and returns its ID.
     *
     * @param resource the resource the command acts on
     * @param spec the command
     * @param clientId the caller's ID, or null if unknown
     * @return the new command's ID
     * @throws CommandRejectedException {@code shutting-down} (503), {@code unknown-resource} (404),
     *     {@code device-offline} (503) or {@code queue-full} (429)
     * @throws IllegalStateException if the spec breaks one of its invariants (a bug in the service)
     */
    public CommandId enqueue(ResourceId resource, CommandSpec spec, String clientId) {
        Objects.requireNonNull(spec, "spec");
        if (!accepting) {
            throw Problems.shuttingDown();
        }
        ResourceQueue queue = queueFor(resource).orElseThrow(() -> Problems.unknownResource(resource));
        CommandInvariants.check(spec);
        CommandId id = new CommandId(deps.ids().get());
        QueuedCommand command = new QueuedCommand(spec, id, resource, deps.clock().instant(),
            clientId == null ? UNKNOWN_CLIENT : clientId);
        if (spec instanceof RampCommand) {
            // A re-post of a ramp that is already there is answered with it, even if the device is offline now.
            Optional<CommandId> existing = queue.existingRamp(command);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        if (deps.availability().offline(resource, deps.store().get(resource))) {
            throw Problems.deviceOffline(resource);
        }
        return queue.enqueue(command);
    }

    /**
     * Removes the queued commands of a family on one resource that were accepted before the command {@code into},
     * and records each as superseded by it. A command accepted after {@code into} is kept, and so is the running
     * command, which is only named in the result when it is of the family and was accepted before {@code into}.
     * It takes that one queue's lock and no other, so a caller sweeping several resources holds two locks never.
     *
     * @param resource the resource whose queue is swept
     * @param family the family to sweep
     * @param into the superseding command, which may be queued or running anywhere, or already finished
     * @return how many commands were removed and the running one that came before, if any
     * @throws IllegalArgumentException if the resource is not registered or {@code into} is unknown or expired
     */
    public Sweep supersedeQueued(ResourceId resource, CommandFamily family, CommandId into) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(into, "into");
        ResourceQueue queue = requireQueue(resource);
        long intoSequence = sequenceOf(into).orElseThrow(() -> new IllegalArgumentException(
            "Command is unknown or has expired: " + into));
        return queue.supersedeQueued(family, into, intoSequence);
    }

    /**
     * Names the running command of a family on one resource that was accepted before the command {@code into}, and
     * changes nothing: nothing queued is removed or settled. It is {@link #supersedeQueued}'s second answer on its own,
     * for a caller that must wait for such a command before it sweeps, and may then sweep only the queues it reaches.
     * It takes that one queue's lock and no other.
     *
     * @param resource the resource whose queue is read
     * @param family the family
     * @param into the later command, which may be queued or running anywhere, or already finished
     * @return the running command, or empty if the queue is idle or its running command does not qualify
     * @throws IllegalArgumentException if the resource is not registered or {@code into} is unknown or expired
     */
    public Optional<CommandId> runningBefore(ResourceId resource, CommandFamily family, CommandId into) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(into, "into");
        ResourceQueue queue = requireQueue(resource);
        long intoSequence = sequenceOf(into).orElseThrow(() -> new IllegalArgumentException(
            "Command is unknown or has expired: " + into));
        return queue.runningBefore(family, intoSequence);
    }

    /**
     * Notes that a command applied something of a family to a resource, so an older command of the family that
     * reaches the device later can tell (see {@link #newerApplied}). Call it only once the device has been written.
     *
     * @param resource the resource
     * @param family the family
     * @param by the command that applied, which may be queued or running anywhere, or already finished; a command
     *     that is unknown or has expired has no sequence to record, and nothing is recorded
     * @throws IllegalArgumentException if the resource is not registered
     */
    public void recordApplied(ResourceId resource, CommandFamily family, CommandId by) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(by, "by");
        ResourceQueue queue = requireQueue(resource);
        sequenceOf(by).ifPresent(sequence -> {
            applied.record(resource, family, sequence);
            queue.raiseAppliedSequence(sequence);
        });
    }

    /**
     * Tells whether a command accepted after {@code command} has already applied something of the family to the
     * resource. A command that holds its locks and finds this true should end as {@code dropped_stale} without
     * writing: a newer command's intent is already on the device. It reads one number and takes no queue lock.
     *
     * @param resource the resource
     * @param family the family
     * @param command the command asking, which may be queued or running anywhere, or already finished; a command
     *     that is unknown or has expired is never found stale
     * @return true if a newer command applied
     * @throws IllegalArgumentException if the resource is not registered
     */
    public boolean newerApplied(ResourceId resource, CommandFamily family, CommandId command) {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(command, "command");
        requireQueue(resource);
        return sequenceOf(command).map(sequence -> applied.newerApplied(resource, family, sequence)).orElse(false);
    }

    /** The log of what each family has applied, for the ledger's by-sequence calls (a ramp's member writes). */
    AppliedLog appliedLog() {
        return applied;
    }

    /** The shared budget for taking queue locks at shutdown, starting now, on the shutdown clock. */
    Deadline abortDeadline() {
        return Deadline.after(nanoTime, ABORT_BUDGET);
    }

    /** The link the ramp runner attaches itself to. */
    RampLink rampLink() {
        return ramps;
    }

    /** Whether new commands are still accepted (false once shutdown has begun). */
    boolean accepting() {
        return accepting;
    }

    /** Finds a command's acceptance sequence: in its queue if it is queued or running, else in the outcome store. */
    Optional<Long> sequenceOf(CommandId id) {
        for (ResourceQueue queue : allQueues()) {
            Optional<Long> found = queue.sequenceOf(id);
            if (found.isPresent()) {
                return found;
            }
        }
        return outcomes.sequenceOf(id);
    }

    /**
     * Takes a report from a device. It goes through the resource's queue: the queue lock, then settling, then the
     * state store.
     *
     * @param resource the resource
     * @param reported the reported state record
     * @throws IllegalArgumentException if the resource is not registered
     */
    public void updateReported(ResourceId resource, Object reported) {
        requireQueue(resource).onReported(reported);
    }

    /**
     * Publishes an occurrence through the queues' own state store, for {@link DeviceReports}. It takes the store lock
     * only.
     *
     * @param resource the resource it concerns, which must be registered
     * @param data the event's data
     * @throws IllegalArgumentException if the resource is not registered
     */
    void publishOccurrence(ResourceId resource, Object data) {
        requireQueue(resource);
        deps.store().publishOccurrence(resource, data);
    }

    /**
     * Gives up a resource's settling values, for effects that cross resources (all-off clears every room).
     *
     * @param resource the resource
     * @throws IllegalArgumentException if the resource is not registered
     */
    public void clearSettling(ResourceId resource) {
        requireQueue(resource).clearAllSettling();
    }

    /**
     * Gives up the settling values of the named families of a resource, and keeps those of every other family.
     *
     * @param resource the resource
     * @param families the families to clear
     * @throws IllegalArgumentException if the resource is not registered
     * @throws NullPointerException if {@code families} is null
     */
    public void clearSettling(ResourceId resource, Set<CommandFamily> families) {
        Objects.requireNonNull(families, "families");
        requireQueue(resource).clearSettling(Set.copyOf(families));
    }

    /**
     * Reports where a command is: queued or running from the queues themselves, else its final outcome.
     *
     * @param id the command
     * @return its status, or empty if unknown or expired
     */
    public Optional<CommandStatus> status(CommandId id) {
        Optional<CommandStatus> current = live(id);
        return current.isPresent() ? current : outcomes.find(id);
    }

    /**
     * Returns the narrow view of these queues that a running command is handed through its execution context. It
     * keeps the queues' own public surface from being what a runner depends on; a fresh view each time, since it
     * holds nothing.
     *
     * @return the ledger over these queues
     */
    public CommandLedger ledger() {
        return new QueuesLedger(this);
    }

    /**
     * Returns the outcome store, for {@code await}.
     *
     * @return the store
     */
    public OutcomeStore outcomes() {
        return outcomes;
    }

    /**
     * Returns the resources whose workers shutdown had to abandon.
     *
     * @return the resources, oldest first
     */
    public synchronized List<ResourceId> abandonedWorkers() {
        return List.copyOf(abandoned);
    }

    /**
     * Stops the queues: refuses new commands, lets the queues drain for up to {@code drain}, drops what is left
     * (queued commands as dropped, the running command as abandoned, whose late result is ignored), interrupts the
     * workers and joins them, logging and abandoning any that are stuck. Every command ends with an outcome, even in
     * a queue whose lock is stuck. The waits for the locks share one {@link #ABORT_BUDGET} and the joins one
     * {@link #JOIN_BUDGET}, however many queues there are, so it returns within {@code drain} + 1 s + 2 s and never
     * throws, so the caller's clean-up still runs. An interrupt of the calling thread ends the drain early but not
     * the waits that follow: it is put back when this returns.
     *
     * @param drain how long to let the queues drain
     */
    public void shutdown(Duration drain) {
        boolean interrupted = false;
        try {
            accepting = false;
            drain(Deadline.after(nanoTime, drain));
            interrupted = Thread.interrupted();
            List<ResourceQueue> all = allQueues();
            Deadline abortBy = Deadline.after(nanoTime, ABORT_BUDGET);
            eachQueue(all, queue -> queue.abort(abortBy), "abort");
            eachQueue(all, ResourceQueue::interruptWorker, "interrupt the worker of");
            join(all, Deadline.after(nanoTime, JOIN_BUDGET));
        } catch (RuntimeException e) {
            LOG.error("Queue shutdown failed", e);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** One queue failing must not stop the others from being shut down. */
    private static void eachQueue(List<ResourceQueue> all, Consumer<ResourceQueue> action, String what) {
        for (ResourceQueue queue : all) {
            try {
                action.accept(queue);
            } catch (RuntimeException e) {
                LOG.error("Queue shutdown failed: could not {} {}", what, queue.id().identity(), e);
            }
        }
    }

    private void drain(Deadline deadline) {
        try {
            for (ResourceQueue queue : allQueues()) {
                if (!drained(queue, deadline)) {
                    return;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.warn("Interrupted while draining the queues");
        }
    }

    /** Waits in short slices, so the deadline is re-read from the time source each time. */
    private boolean drained(ResourceQueue queue, Deadline deadline) throws InterruptedException {
        while (true) {
            long remaining = deadline.remainingNanos();
            if (remaining <= 0) {
                return false;
            }
            if (queue.awaitIdle(Math.min(remaining, DRAIN_SLICE_NANOS))) {
                return true;
            }
        }
    }

    /**
     * Joins the workers before the deadline, through any interrupt, and restores the interrupt flag at the end. A
     * join goes round in slices of {@value #JOIN_SLICE_NANOS} ns of real time and reads the deadline's ticker
     * between them, so what ends it is that ticker.
     */
    private void join(List<ResourceQueue> all, Deadline deadline) {
        boolean interrupted = false;
        try {
            for (ResourceQueue queue : all) {
                Thread worker = queue.workerThread();
                long remaining = deadline.remainingNanos();
                while (worker != null && worker.isAlive() && remaining > 0) {
                    try {
                        worker.join(Duration.ofNanos(Math.min(remaining, JOIN_SLICE_NANOS)));
                    } catch (InterruptedException e) {
                        interrupted = true;
                    }
                    remaining = deadline.remainingNanos();
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        for (ResourceQueue queue : all) {
            Thread worker = queue.workerThread();
            if (worker != null && worker.isAlive()) {
                LOG.warn("The worker for {} did not stop within the shutdown budget and is abandoned",
                    queue.id().identity());
                synchronized (this) {
                    abandoned.add(queue.id());
                }
            }
        }
    }

    synchronized List<ResourceQueue> allQueues() {
        return List.copyOf(queues.values());
    }

    /** Finds a registered queue; tests drive it directly through {@code runNext()}. */
    synchronized Optional<ResourceQueue> queueFor(ResourceId resource) {
        return Optional.ofNullable(queues.get(resource));
    }

    ResourceQueue requireQueue(ResourceId resource) {
        return queueFor(resource).orElseThrow(() -> new IllegalArgumentException(
            "Resource is not registered: " + resource.identity()));
    }

    private boolean installed(CommandId id) {
        return allQueues().stream().anyMatch(queue -> queue.ramp().filter(ramp -> ramp.id().equals(id)).isPresent());
    }

    private Optional<CommandStatus> live(CommandId id) {
        for (ResourceQueue queue : allQueues()) {
            Optional<CommandStatus> status = queue.live(id);
            if (status.isPresent()) {
                return status;
            }
        }
        return Optional.empty();
    }
}
