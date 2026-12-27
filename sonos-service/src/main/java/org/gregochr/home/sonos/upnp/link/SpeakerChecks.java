package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides when each player is checked (ADR-0043); what a check found is {@link PlayerHealth}'s business. There is
 * never more than one check of a player at a time, and:
 * <ul>
 *   <li>a request ({@link #ask}) runs at once, unless a check of that player started within {@link #SPACING}: then
 *       one trailing check runs {@link #SPACING} after that start, however many requests arrive meanwhile;</li>
 *   <li>a request at once ({@link #askAtOnce}, a sign of life) is not spaced by {@link #SPACING} but by
 *       {@link #SIGN_SPACING}, again with one trailing;</li>
 *   <li>the periodic probe ({@link #periodic}) always runs, or joins the check that is running;</li>
 *   <li>a player that has just appeared, gone offline or come back is also checked every {@link #QUICK_PERIOD} for
 *       {@link #QUICK_WINDOW}.</li>
 * </ul>
 * Asking only enqueues. It is made from command threads that hold locks: it takes only this monitor (and, inside it,
 * reads which players are tracked), never blocks, never throws, and does nothing once stopped or for a player that is
 * not tracked.
 *
 * @param <T> what a check finds
 */
final class SpeakerChecks<T> implements HealthWatcher {

    /** The least time between the starts of two checks that {@link #ask} causes. */
    static final Duration SPACING = PlayerHealth.SILENCE_APART;
    /** The least time between the starts of two checks that {@link #askAtOnce} causes. */
    static final Duration SIGN_SPACING = Duration.ofSeconds(2);
    /** How often a player that has just appeared or changed is checked. */
    static final Duration QUICK_PERIOD = Duration.ofSeconds(10);
    /** For how long it is checked that often. */
    static final Duration QUICK_WINDOW = Duration.ofMinutes(2);

    private static final Logger LOG = LoggerFactory.getLogger(SpeakerChecks.class);

    /** What is wanted of one player. All of it is guarded by the monitor of the checks. */
    private final class Entry {
        /** The check that is running, or null. */
        private CompletableFuture<T> running;
        /** The earliest start of the next check that {@link #ask} causes; null before the first check. */
        private Deadline spaced;
        /** When the check {@link #ask} wants is due, or null if none is wanted. */
        private Deadline due;
        private ScheduledHandle dueTimer;
        /** Whether a check is wanted at once. */
        private boolean atOnce;
        /** The earliest start of the next check {@link #askAtOnce} causes; null before the first. */
        private Deadline atOnceSpaced;
        private ScheduledHandle atOnceTimer;
        private Deadline quickUntil;
        private ScheduledHandle quickTimer;
    }

    /** A check to hand to the executor, once the monitor is released. */
    private record Start<T>(PlayerId player, CompletableFuture<T> done, PlayerHealth.Mark mark) {
    }

    private final LongSupplier ticker;
    private final Scheduler scheduler;
    private final Executor executor;
    private final Predicate<PlayerId> tracked;
    private final Function<PlayerId, PlayerHealth.Mark> marks;
    private final BiFunction<PlayerId, PlayerHealth.Mark, T> check;
    private final Map<PlayerId, Entry> entries = new HashMap<>();
    private boolean stopped;

    /**
     * Builds the checks.
     *
     * @param ticker the monotonic source the spacing is measured on
     * @param scheduler runs the trailing and quick checks
     * @param executor runs the checks
     * @param tracked whether the topology names a player
     * @param marks takes a player's mark when a check of it is claimed; it takes no lock, as it is called with this
     *              one held
     * @param check makes one check of a player, given the mark of its claim; it blocks, and it runs on the executor,
     *              which may be some time after the claim. A check is ordered by its claim for everything: what is
     *              heard from the player between the claim and the run outdates or voids its failures
     */
    SpeakerChecks(LongSupplier ticker, Scheduler scheduler, Executor executor, Predicate<PlayerId> tracked,
                  Function<PlayerId, PlayerHealth.Mark> marks, BiFunction<PlayerId, PlayerHealth.Mark, T> check) {
        this.ticker = ticker;
        this.scheduler = scheduler;
        this.executor = executor;
        this.tracked = tracked;
        this.marks = marks;
        this.check = check;
    }

    /**
     * A player has just appeared: it is checked at once, and often for a while.
     *
     * @param player the player
     */
    void appeared(PlayerId player) {
        Start<T> start;
        synchronized (this) {
            Entry entry = entryOf(player);
            if (entry == null) {
                return;
            }
            quicken(player, entry);
            start = wanted(player, entry);
        }
        run(start);
    }

    @Override
    public void ask(PlayerId player) {
        Start<T> start;
        synchronized (this) {
            Entry entry = entryOf(player);
            start = entry == null ? null : wanted(player, entry);
        }
        run(start);
    }

    @Override
    public void askAtOnce(PlayerId player) {
        Start<T> start;
        synchronized (this) {
            Entry entry = entryOf(player);
            if (entry == null) {
                return;
            }
            entry.atOnce = true;
            start = startIfDue(player, entry);
        }
        run(start);
    }

    @Override
    public void turned(PlayerId player) {
        synchronized (this) {
            Entry entry = entryOf(player);
            if (entry != null) {
                quicken(player, entry);
            }
        }
    }

    @Override
    public void forgotten(PlayerId player) {
        synchronized (this) {
            Entry entry = entries.remove(player);
            if (entry != null) {
                cancel(entry);
            }
        }
    }

    /**
     * The periodic probe of a player: it starts a check, or joins the one that is running.
     *
     * @param player the player
     * @return what the check finds, or null if it could not be made
     */
    CompletableFuture<T> periodic(PlayerId player) {
        CompletableFuture<T> done;
        Start<T> start;
        synchronized (this) {
            if (stopped) {
                return CompletableFuture.completedFuture(null);
            }
            Entry entry = entries.computeIfAbsent(player, key -> new Entry());
            if (entry.running != null) {
                return entry.running;
            }
            start = begin(player, entry);
            done = start.done();
        }
        run(start);
        return done;
    }

    /** Ends the work: nothing that is wanted or waiting runs after this. */
    synchronized void stop() {
        stopped = true;
        entries.values().forEach(SpeakerChecks.this::cancel);
    }

    /** The entry of a player that may be checked, or null. */
    private Entry entryOf(PlayerId player) {
        if (stopped || !tracked.test(player)) {
            return null;
        }
        return entries.computeIfAbsent(player, key -> new Entry());
    }

    private Start<T> wanted(PlayerId player, Entry entry) {
        if (entry.due == null) {
            entry.due = entry.spaced == null || entry.spaced.hasPassed() ? Deadline.after(ticker, Duration.ZERO)
                : entry.spaced;
        }
        return startIfDue(player, entry);
    }

    /** Starts a check if one is wanted now and none is running; else sets a timer for when one will be. */
    private Start<T> startIfDue(PlayerId player, Entry entry) {
        if (stopped || entry.running != null) {
            return null;
        }
        boolean atOnce = entry.atOnce && (entry.atOnceSpaced == null || entry.atOnceSpaced.hasPassed());
        if (atOnce) {
            entry.atOnceSpaced = Deadline.after(ticker, SIGN_SPACING);
            return begin(player, entry);
        }
        if (entry.due != null && entry.due.hasPassed()) {
            return begin(player, entry);
        }
        if (entry.atOnce && entry.atOnceTimer == null) {
            entry.atOnceTimer = later(entry.atOnceSpaced.remaining(), () -> fired(player, entry, true));
        }
        if (entry.due != null && entry.dueTimer == null) {
            entry.dueTimer = later(entry.due.remaining(), () -> fired(player, entry, false));
        }
        return null;
    }

    /** Claims the player for a check, which satisfies what it is in time for. The monitor is held. */
    private Start<T> begin(PlayerId player, Entry entry) {
        entry.running = new CompletableFuture<>();
        entry.atOnce = false;
        entry.atOnceTimer = cancel(entry.atOnceTimer);
        if (entry.due != null && entry.due.hasPassed()) {
            entry.due = null;
            entry.dueTimer = cancel(entry.dueTimer);
        }
        // The mark's reading orders the check and, taken before the spacing is, never lets the next start too soon.
        PlayerHealth.Mark mark = marks.apply(player);
        entry.spaced = Deadline.after(ticker, SPACING);
        return new Start<>(player, entry.running, mark);
    }

    private void fired(PlayerId player, Entry entry, boolean atOnce) {
        Start<T> start;
        synchronized (this) {
            if (entries.get(player) != entry) {
                return;
            }
            if (atOnce) {
                entry.atOnceTimer = null;
            } else {
                entry.dueTimer = null;
            }
            start = startIfStillTracked(player, entry);
        }
        run(start);
    }

    /** For a check that was waiting: the topology may have dropped its player meanwhile. The monitor is held. */
    private Start<T> startIfStillTracked(PlayerId player, Entry entry) {
        if (!tracked.test(player)) {
            entries.remove(player);
            cancel(entry);
            return null;
        }
        return startIfDue(player, entry);
    }

    /** Checks the player often from now on, for {@link #QUICK_WINDOW}. The monitor is held. */
    private void quicken(PlayerId player, Entry entry) {
        entry.quickUntil = Deadline.after(ticker, QUICK_WINDOW);
        if (entry.quickTimer == null) {
            entry.quickTimer = later(QUICK_PERIOD, () -> quick(player, entry));
        }
    }

    private void quick(PlayerId player, Entry entry) {
        Start<T> start;
        synchronized (this) {
            if (stopped || entries.get(player) != entry) {
                return;
            }
            entry.quickTimer = null;
            if (entry.quickUntil.remainingNanos() < 0) {
                return;
            }
            entry.quickTimer = later(QUICK_PERIOD, () -> quick(player, entry));
            start = wanted(player, entry);
        }
        run(start);
    }

    /**
     * Hands a check to the executor, outside the monitor. One that is not taken is dropped, whatever was thrown: left
     * as running it would end every later check of the player, and the probe would wait for it for ever.
     */
    private void run(Start<T> start) {
        if (start == null) {
            return;
        }
        boolean taken = false;
        try {
            executor.execute(() -> make(start));
            taken = true;
        } catch (RuntimeException e) {
            LOG.debug("A check was not run: {}", e.getClass().getSimpleName());
        } finally {
            if (!taken) {
                finish(start, null);
            }
        }
    }

    private void make(Start<T> start) {
        T found = null;
        try {
            if (!isStopped()) {
                found = check.apply(start.player(), start.mark());
            }
        } catch (RuntimeException e) {
            LOG.warn("A check of a speaker failed: {}", e.getClass().getSimpleName());
        } finally {
            finish(start, found);
        }
    }

    private synchronized boolean isStopped() {
        return stopped;
    }

    private void finish(Start<T> start, T found) {
        Start<T> next = null;
        synchronized (this) {
            Entry entry = entries.get(start.player());
            if (entry != null && entry.running == start.done()) {
                entry.running = null;
                next = startIfStillTracked(start.player(), entry);
            }
        }
        start.done().complete(found);
        run(next);
    }

    /**
     * Sets a timer. Its task runs on the scheduler's own thread, as it only takes this monitor and hands the check
     * on: handed to the executor first, a rejected timer would be lost and its field left set for ever.
     */
    private ScheduledHandle later(Duration delay, Runnable task) {
        try {
            return scheduler.schedule(task, delay);
        } catch (RuntimeException e) {
            LOG.debug("A check was not scheduled: {}", e.getClass().getSimpleName());
            return null;
        }
    }

    private void cancel(Entry entry) {
        entry.atOnceTimer = cancel(entry.atOnceTimer);
        entry.dueTimer = cancel(entry.dueTimer);
        entry.quickTimer = cancel(entry.quickTimer);
    }

    /** Cancels a timer, if there is one; gives null, to be stored in its place. */
    private static ScheduledHandle cancel(ScheduledHandle timer) {
        if (timer != null) {
            timer.cancel();
        }
        return null;
    }
}
