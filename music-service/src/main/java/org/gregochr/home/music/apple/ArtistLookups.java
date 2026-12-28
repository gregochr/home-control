package org.gregochr.home.music.apple;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.music.provider.ArtistNames;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.time.Backoff;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Looks up the artists of the list's albums and tracks, many ids at a time, and keeps each for a day. Playlists
 * cannot be looked up, and stations are not Apple's. The calls run on a thread of their own, never on the one that
 * reads the file or the platform's scheduler.
 *
 * <p>A name once known is not taken away: if Apple does not answer, or no longer has the id, it stays. After a failure
 * it tries again after 30 s, doubling to an hour.
 */
final class ArtistLookups implements ArtistNames {

    static final int BATCH = 50;
    static final Duration KEPT = Duration.ofDays(1);
    static final Duration TURN = Duration.ofSeconds(2);
    static final Duration FIRST_RETRY = Duration.ofSeconds(30);
    static final Duration LAST_RETRY = Duration.ofHours(1);
    private static final Duration SHORT_WAIT = Duration.ofSeconds(1);

    private static final Logger LOG = LoggerFactory.getLogger(ArtistLookups.class);

    private record Looked(String artist, long at) {
    }

    private final AppleApi api;
    private final CallGate gate;
    private final Scheduler scheduler;
    private final LongSupplier ticker;
    private final Executor worker;
    private final Backoff backoff;

    /** Held while the listener is told, so that once stop() returns it is told nothing more. */
    private final Object telling = new Object();
    private Set<MusicItem> wanted = new LinkedHashSet<>();
    private final Map<MusicItem, Looked> known = new HashMap<>();
    private Runnable listener;
    private ScheduledHandle next;
    private Thread running;
    private boolean working;
    private boolean stopped;
    private boolean untold;
    /** Set when items are added while a look is running, which may already have decided there is nothing to do. */
    private boolean addedMeanwhile;
    private int failures;

    ArtistLookups(AppleApi api, CallGate gate, Scheduler scheduler, LongSupplier ticker, Executor worker) {
        this(api, gate, scheduler, ticker, worker, new SecureRandom());
    }

    ArtistLookups(AppleApi api, CallGate gate, Scheduler scheduler, LongSupplier ticker, Executor worker,
            RandomGenerator random) {
        this.api = api;
        this.gate = gate;
        this.scheduler = scheduler;
        this.ticker = ticker;
        this.worker = worker;
        this.backoff = new Backoff(FIRST_RETRY, LAST_RETRY, random);
    }

    @Override
    public synchronized Known<String> artist(MusicItem item) {
        if (!ArtistNames.hasArtist(item)) {
            return Known.of(null);
        }
        Looked found = known.get(item);
        return found == null ? Known.unknown() : Known.of(found.artist());
    }

    @Override
    public synchronized void wanted(Collection<MusicItem> items) {
        Set<MusicItem> now = new LinkedHashSet<>();
        for (MusicItem item : items) {
            // Only Apple Music has albums and tracks.
            if (ArtistNames.hasArtist(item)) {
                now.add(item);
            }
        }
        wanted = now;
        known.keySet().retainAll(now);
        // While backing off after a failure the new items go with the retry. A look with nothing new asks nothing.
        if (failures == 0) {
            addedMeanwhile = working;
            arm(Duration.ZERO);
        }
    }

    /** Starts looking up. The listener is told, on the lookups' thread, when a name has changed. */
    synchronized void start(Runnable changed) {
        listener = Objects.requireNonNull(changed, "changed");
        arm(Duration.ZERO);
    }

    void stop() {
        synchronized (telling) {
            synchronized (this) {
                stopped = true;
                if (next != null) {
                    next.cancel();
                }
                if (running != null) {
                    running.interrupt();
                }
            }
        }
    }

    /** Arranges the next look, instead of any arranged before. */
    private synchronized void arm(Duration delay) {
        if (stopped || listener == null) {
            return;
        }
        if (next != null) {
            next.cancel();
        }
        next = scheduler.schedule(this::tick, delay);
    }

    private void tick() {
        synchronized (this) {
            if (stopped || working) {
                return;
            }
            working = true;
        }
        // Outside the lock: an executor may run the work on the caller.
        boolean handedOver = false;
        try {
            worker.execute(this::work);
            handedOver = true;
        } catch (RuntimeException e) {
            LOG.error("Looking up names could not start error={}", e.getClass().getName());
        } finally {
            // Also for an Error, such as no thread to be had, which goes on to the caller.
            if (!handedOver) {
                finished(retry());
            }
        }
    }

    private void work() {
        synchronized (this) {
            running = Thread.currentThread();
        }
        Duration again = null;
        try {
            again = step();
            tell();
        } catch (InterruptedException e) {
            // Only stop() interrupts.
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            LOG.error("Looking up names failed error={}", e.getClass().getName());
            again = retry();
        } finally {
            finished(again);
        }
    }

    /** Arranges the look after this one: at once if items came meanwhile and nothing has failed. */
    private synchronized void finished(Duration again) {
        running = null;
        working = false;
        Duration delay = addedMeanwhile && failures == 0 ? Duration.ZERO : again;
        addedMeanwhile = false;
        if (delay != null) {
            arm(delay);
        }
    }

    /** Looks up one batch, and says when to look again: null when there is nothing to wait for. */
    private Duration step() throws InterruptedException {
        List<MusicItem> batch;
        synchronized (this) {
            long now = ticker.getAsLong();
            batch = wanted.stream().filter(item -> due(item, now)).limit(BATCH).toList();
            if (batch.isEmpty()) {
                // Nothing is left to retry, so nothing should hold the next new item back.
                failures = 0;
                return untilDue(now);
            }
        }
        if (!gate.acquire(CallGate.Use.LIST, Deadline.after(ticker, TURN))) {
            Duration free = gate.freeIn(CallGate.Use.LIST);
            return free.isZero() ? SHORT_WAIT : free;
        }
        Map<MusicItem, String> artists;
        try {
            artists = api.lookup(batch);
        } catch (AppleFailure e) {
            return retry();
        } finally {
            gate.release();
        }
        keep(batch, artists);
        return Duration.ZERO;
    }

    private synchronized void keep(List<MusicItem> batch, Map<MusicItem, String> artists) {
        failures = 0;
        long now = ticker.getAsLong();
        for (MusicItem item : batch) {
            if (wanted.contains(item)) {
                Known<String> before = artist(item);
                // Apple has answered: without this id there is no artist to tell, unless one was known before
                String after = artists.getOrDefault(item, before.value());
                known.put(item, new Looked(after, now));
                untold |= !before.equals(Known.of(after));
            }
        }
    }

    private void tell() {
        synchronized (telling) {
            synchronized (this) {
                if (stopped || !untold) {
                    return;
                }
            }
            listener.run();
            synchronized (this) {
                untold = false;
            }
        }
    }

    private synchronized Duration retry() {
        return backoff.delay(failures++);
    }

    private boolean due(MusicItem item, long now) {
        Looked found = known.get(item);
        return found == null || now - found.at() >= KEPT.toNanos();
    }

    private Duration untilDue(long now) {
        return wanted.stream().filter(known::containsKey)
            .map(item -> Duration.ofNanos(known.get(item).at() + KEPT.toNanos() - now))
            .min(Duration::compareTo).orElse(null);
    }
}
