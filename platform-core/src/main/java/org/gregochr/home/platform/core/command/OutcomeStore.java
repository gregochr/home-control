package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.SequencedMap;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;

/**
 * Final outcomes, kept for 10 minutes or 1,000 entries, and the waiters that follow a command to its end.
 *
 * <p>It holds final outcomes only: queued and running commands are found through the {@code live} lookup (the
 * queues themselves), so a long wait can't expire them. Merge and supersession links are path-compressed: when a
 * command is itself merged or superseded, every earlier {@code into} that pointed at it is rewritten to point at
 * the survivor, so a chain is one hop.
 *
 * <p>{@link #record} only changes the map, under this store's own short lock, so queues may call it under their
 * lock. Waiters are completed by {@link #wake()}, which callers invoke after releasing their locks.
 */
public final class OutcomeStore {

    /** How long a final outcome is kept. */
    public static final Duration TTL = Duration.ofMinutes(10);

    /** How many final outcomes are kept. */
    public static final int CAPACITY = 1000;

    private static final long TTL_NANOS = TTL.toNanos();

    /** A final outcome with what the 2c listing needs: the acceptance sequence, the caller and the times. */
    private record Entry(CommandId id, String command, Outcome outcome, long recordedTick, long sequence,
            ResourceId resource, Caller caller) {

        CommandStatus status() {
            return new CommandStatus(id, command, CommandStatus.Phase.FINAL, outcome, caller.clientId(),
                caller.enqueuedAt(), caller.startedAt(), caller.finishedAt());
        }

        Entry redirected(CommandId survivor) {
            return new Entry(id, command, outcome.redirected(survivor), recordedTick, sequence, resource, caller);
        }
    }

    /**
     * One line of {@code GET /v1/commands}: a final outcome and the resource the command acted on.
     *
     * @param status the command's final status
     * @param resource the resource it acted on
     */
    public record Listed(CommandStatus status, ResourceId resource) {
    }

    private record Caller(String clientId, Instant enqueuedAt, Instant startedAt, Instant finishedAt) {
    }

    private record Followed(CommandStatus first, CommandStatus last) {

        /**
         * The status a waiter reports: the survivor's, under the original's ID. If the chain ends at a merged or
         * superseded command (its survivor has expired), the waiter sees the original as still queued: such
         * outcomes never reach a wait response.
         */
        CommandStatus asSeenBy(CommandId original) {
            if (last.phase() == CommandStatus.Phase.FINAL && !last.terminal()) {
                return new CommandStatus(original, first.command(), CommandStatus.Phase.QUEUED, null,
                    first.clientId(), first.enqueuedAt(), null, null);
            }
            return new CommandStatus(original, first.command(), last.phase(), last.outcome(), first.clientId(),
                first.enqueuedAt(), last.startedAt(), last.finishedAt());
        }
    }

    /**
     * What a wait for a ramp ended with.
     *
     * @param status the command's status when the wait ended
     * @param installed true if the wait ended because the ramp was installed (the command is not final), false if it
     *     ended because the command reached its final outcome or the wait ran out
     */
    public record Started(CommandStatus status, boolean installed) {
    }

    private final class Waiter {
        private final CommandId original;
        private final WaitMode mode;
        private volatile boolean started;
        private final CompletableFuture<CommandStatus> future = new CompletableFuture<>();
        private volatile ScheduledHandle deadline;

        Waiter(CommandId original, WaitMode mode) {
            this.original = original;
            this.mode = mode;
        }

        void evaluate() {
            if (future.isDone()) {
                finish(() -> { });
                return;
            }
            Optional<Followed> followed = follow(original);
            if (followed.isEmpty()) {
                finish(() -> future.completeExceptionally(Problems.unknownCommand()));
            } else if (followed.get().last().terminal()) {
                finish(() -> future.complete(followed.get().asSeenBy(original)));
            } else if (mode == WaitMode.UNTIL_STARTED && installed.test(followed.get().last().commandId())) {
                Followed seen = afterInstalled(followed.get());
                started = !seen.last().terminal();
                finish(() -> future.complete(seen.asSeenBy(original)));
            }
        }

        /** The status read again once the ramp is known installed, so it cannot be older than the install. */
        private Followed afterInstalled(Followed before) {
            return follow(original).orElse(before);
        }

        void expire() {
            Optional<Followed> followed = follow(original);
            if (followed.isEmpty()) {
                finish(() -> future.completeExceptionally(Problems.unknownCommand()));
            } else {
                Followed seen = followed.get();
                if (mode == WaitMode.UNTIL_STARTED && !seen.last().terminal()
                        && installed.test(seen.last().commandId())) {
                    seen = afterInstalled(seen);
                    started = !seen.last().terminal();
                }
                Followed answer = seen;
                finish(() -> future.complete(answer.asSeenBy(original)));
            }
        }

        private void finish(Runnable completion) {
            waiters.remove(this);
            ScheduledHandle handle = deadline;
            if (handle != null) {
                handle.cancel();
            }
            completion.run();
        }
    }

    private final LongSupplier ticker;
    private final Scheduler scheduler;
    private final Function<CommandId, Optional<CommandStatus>> live;
    private final Predicate<CommandId> installed;
    private final SequencedMap<CommandId, Entry> entries = new LinkedHashMap<>();
    private final Map<CommandId, Set<CommandId>> pointers = new HashMap<>();
    private final Set<Waiter> waiters = ConcurrentHashMap.newKeySet();

    /**
     * Creates a store whose entries age on a monotonic ticker, so a step of the wall clock neither expires them
     * early nor keeps them for ever.
     *
     * @param ticker the monotonic source (nanoseconds) that ages and expires entries
     * @param scheduler fires {@code await} deadlines
     * @param live finds a command that is queued or running; it must not call back into this store's lock
     */
    public OutcomeStore(LongSupplier ticker, Scheduler scheduler,
            Function<CommandId, Optional<CommandStatus>> live) {
        this(ticker, scheduler, live, id -> false);
    }

    /**
     * As {@link #OutcomeStore(LongSupplier, Scheduler, Function)}, for queues that can install a ramp.
     *
     * @param ticker the monotonic source (nanoseconds) that ages and expires entries
     * @param scheduler fires {@code await} deadlines
     * @param live finds a command that is queued or running; it must not call back into this store's lock
     * @param installed tells whether a command is a ramp that is installed (begun and running on its schedule)
     */
    public OutcomeStore(LongSupplier ticker, Scheduler scheduler,
            Function<CommandId, Optional<CommandStatus>> live, Predicate<CommandId> installed) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.scheduler = scheduler;
        this.live = live;
        this.installed = installed;
    }

    /**
     * Records a command's final outcome, with the acceptance sequence and the caller and times the 2c listing
     * needs. Waiters are not woken: call {@link #wake()} once no lock is held.
     *
     * @param command the command
     * @param outcome how it ended
     * @param startedAt when it started running, or null if it never did
     * @param finishedAt when it ended
     */
    public synchronized void record(QueuedCommand command, Outcome outcome, Instant startedAt, Instant finishedAt) {
        long now = ticker.getAsLong();
        purge(now);
        entries.put(command.id(), new Entry(command.id(), command.spec().name(), outcome, now, command.sequence(),
            command.resource(), new Caller(command.clientId(), command.enqueuedAt(), startedAt, finishedAt)));
        outcome.survivor().ifPresent(survivor -> {
            redirectPointers(command.id(), survivor);
            pointers.computeIfAbsent(survivor, key -> new LinkedHashSet<>()).add(command.id());
        });
        while (entries.size() > CAPACITY) {
            evict(entries.keySet().iterator().next());
        }
    }

    /**
     * Returns a command's final status, if it has one and it hasn't expired.
     *
     * @param id the command
     * @return its final status, or empty
     */
    public Optional<CommandStatus> find(CommandId id) {
        return entry(id).map(Entry::status);
    }

    /**
     * Lists final outcomes, newest recorded first, for the admin and debugging view {@code GET /v1/commands}. It
     * is read-only and lists only what the store holds: commands that are still queued or running are not in it.
     *
     * @param resourcePath only commands on this resource ({@code rooms/lounge}), or null for every resource
     * @param clientId only commands from this caller, or null for every caller
     * @param limit the most entries to return; zero or negative returns none
     * @return the matching entries
     */
    public synchronized List<Listed> recent(String resourcePath, String clientId, int limit) {
        purge(ticker.getAsLong());
        List<Listed> listed = new ArrayList<>();
        for (Entry entry : entries.sequencedValues().reversed()) {
            if (listed.size() >= limit) {
                break;
            }
            if ((resourcePath == null || resourcePath.equals(entry.resource().path()))
                    && (clientId == null || clientId.equals(entry.caller().clientId()))) {
                listed.add(new Listed(entry.status(), entry.resource()));
            }
        }
        return listed;
    }

    /**
     * Returns the acceptance sequence of a command that has finished.
     *
     * @param id the command
     * @return its sequence, or empty if it is unknown or has expired
     */
    public Optional<Long> sequenceOf(CommandId id) {
        return entry(id).map(Entry::sequence);
    }

    /**
     * Re-checks every waiter. Call it after recording outcomes, with no lock held, because it completes futures.
     */
    public void wake() {
        for (Waiter waiter : waiters) {
            waiter.evaluate();
        }
    }

    /**
     * Waits for a command's terminal outcome. The waiter is registered before the first check, so no wake-up is
     * lost, and its deadline is scheduled before it is registered, so a wake never finishes it without the timer.
     * It follows a merge or supersession to the survivor, keeping the original deadline, and completes only
     * on {@code succeeded} (including noop), {@code failed}, {@code dropped_stale} or {@code abandoned}, with the
     * original command's ID
     * in the status. At the deadline it completes with the latest status of the command it is following. A command
     * that is unknown or has expired completes exceptionally with a {@code not-found} rejection.
     *
     * @param id the command
     * @param wait how long to wait at most
     * @return a future that completes with the status
     */
    public CompletableFuture<CommandStatus> await(CommandId id, Duration wait) {
        return await(id, wait, WaitMode.UNTIL_FINAL);
    }

    /**
     * As {@link #await(CommandId, Duration)}, but it also completes, with the running status, once the command is a
     * ramp that has been installed (STEP-9 2.8, R21), and says which of the two happened.
     *
     * @param id the command
     * @param wait how long to wait at most
     * @return a future that completes with the status and whether the ramp was installed
     */
    public CompletableFuture<Started> awaitStarted(CommandId id, Duration wait) {
        Waiter waiter = register(id, wait, WaitMode.UNTIL_STARTED);
        return waiter.future.thenApply(status -> new Started(status, waiter.started));
    }

    CompletableFuture<CommandStatus> await(CommandId id, Duration wait, WaitMode mode) {
        return register(id, wait, mode).future;
    }

    private Waiter register(CommandId id, Duration wait, WaitMode mode) {
        Waiter waiter = new Waiter(id, mode);
        // The deadline is set before the waiter is visible to a wake, so a wake that finishes it always finds the
        // timer to cancel. A deadline that fires before the waiter is added leaves a finished waiter, which the
        // evaluation below removes.
        waiter.deadline = scheduler.schedule(waiter::expire, wait);
        waiters.add(waiter);
        waiter.evaluate();
        return waiter;
    }

    private Optional<Followed> follow(CommandId original) {
        Optional<CommandStatus> first = lookup(original);
        if (first.isEmpty()) {
            return Optional.empty();
        }
        CommandStatus current = first.get();
        while (current.phase() == CommandStatus.Phase.FINAL && current.outcome().survivor().isPresent()) {
            Optional<CommandStatus> next = lookup(current.outcome().survivor().get());
            if (next.isEmpty()) {
                break;
            }
            current = next.get();
        }
        return Optional.of(new Followed(first.get(), current));
    }

    private Optional<CommandStatus> lookup(CommandId id) {
        Optional<CommandStatus> status = find(id);
        if (status.isPresent()) {
            return status;
        }
        Optional<CommandStatus> running = live.apply(id);
        // A command that finished between the two looks is in the map by now, because queues record an outcome in
        // the same critical section that takes the command out.
        return running.isPresent() ? running : find(id);
    }

    private synchronized Optional<Entry> entry(CommandId id) {
        purge(ticker.getAsLong());
        return Optional.ofNullable(entries.get(id));
    }

    private void redirectPointers(CommandId from, CommandId survivor) {
        Set<CommandId> earlier = pointers.remove(from);
        if (earlier == null) {
            return;
        }
        for (CommandId id : earlier) {
            Entry old = entries.get(id);
            if (old != null) {
                entries.put(id, old.redirected(survivor));
                pointers.computeIfAbsent(survivor, key -> new LinkedHashSet<>()).add(id);
            }
        }
    }

    private void purge(long now) {
        Iterator<Entry> oldest = entries.values().iterator();
        while (oldest.hasNext()) {
            Entry entry = oldest.next();
            if (now - entry.recordedTick() < TTL_NANOS) {
                return;
            }
            evict(entry.id());
            oldest = entries.values().iterator();
        }
    }

    private void evict(CommandId id) {
        Entry removed = entries.remove(id);
        pointers.remove(id);
        removed.outcome().survivor().ifPresent(survivor -> {
            Set<CommandId> siblings = pointers.get(survivor);
            if (siblings != null) {
                siblings.remove(id);
                if (siblings.isEmpty()) {
                    pointers.remove(survivor);
                }
            }
        });
    }
}
