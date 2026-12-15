package org.gregochr.home.sonos.art;

import java.time.Duration;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.function.Function;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtSourceKey;

/**
 * The art cache and its single flight (STEP-8, "Cache and concurrency").
 *
 * <p>An answer is kept by (source, art id), where the source is a speaker or an outside host (an
 * {@link ArtSourceKey}), so the same reference fetched from another speaker is another entry. At most
 * {@link ArtLimits#entries()} answers and {@link ArtLimits#bytes()} bytes of image are kept, least recently used
 * first out. An image, a no-art, a timeout and a device error expire after their own times (a timeout
 * and an error share the short failure time), all measured on the monotonic ticker, so a step of the wall clock
 * changes nothing; the other answers (offline, busy, a source that has gone) are never kept. One lock guards the
 * maps and no I/O runs under it.
 *
 * <p>Requests for a key that is being fetched share the fetch: the first is its leader and fetches on its own thread,
 * and the rest wait for the leader's answer. The flight has one deadline, made when it starts: the leader's slot
 * waits and its fetch run within it, and the followers wait on it, so a follower cannot give up while the leader
 * succeeds; they wait a short {@linkplain #POST_FETCH_GRACE grace} past it for the leader's own bounded work
 * after its fetch ends. At most {@link ArtLimits#waiters()} requests wait in all, followers and slot waiters
 * together (one {@link WaiterBudget}); the next one is told {@code busy}. A leader whose load throws completes the
 * flight exceptionally, so its followers fail with it rather than wait.
 */
final class ArtCache {

    /**
     * What an answer is kept under.
     *
     * @param source the speaker or outside host the image was asked of
     * @param artId the art's keyed id
     */
    record Key(ArtSourceKey source, String artId) {

        @Override
        public String toString() {
            return "Key[redacted]";
        }
    }

    private record Entry(ArtAnswer answer, long expiresAt, long size) {
    }

    private static final class Flight {

        private final CompletableFuture<ArtAnswer> future = new CompletableFuture<>();
        private final Deadline deadline;

        Flight(Deadline deadline) {
            this.deadline = deadline;
        }
    }

    /**
     * How long past the flight's deadline a follower still waits: the leader's bounded work after its fetch ends (the
     * type and size checks, the copy, keeping the answer) can run a little past the deadline, and a follower must not
     * answer 504 for a flight that is about to succeed.
     */
    static final Duration POST_FETCH_GRACE = Duration.ofMillis(250);

    private final LongSupplier ticker;
    private final ArtLimits limits;
    private final Duration grace;
    private final WaiterBudget waiters;
    private final Object lock = new Object();
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Key, Flight> flights = new HashMap<>();
    private long bytes;

    ArtCache(LongSupplier ticker, ArtLimits limits) {
        this(ticker, limits, POST_FETCH_GRACE);
    }

    ArtCache(LongSupplier ticker, ArtLimits limits, Duration grace) {
        this(ticker, limits, grace, new WaiterBudget(limits.waiters()));
    }

    ArtCache(LongSupplier ticker, ArtLimits limits, Duration grace, WaiterBudget waiters) {
        this.ticker = ticker;
        this.limits = limits;
        this.grace = grace;
        this.waiters = waiters;
    }

    /**
     * Answers from the cache, or from the flight already fetching the key, or by loading.
     *
     * @param key what the answer is kept under
     * @param loader fetches the answer, on this thread, if there is no cached answer and no flight; it is given the
     *     flight's deadline, which is the one the followers wait on, so the leader and its followers end together
     * @return the answer
     * @throws IllegalStateException if the flight this call followed failed
     */
    ArtAnswer get(Key key, Function<Deadline, ArtAnswer> loader) {
        Flight flight;
        boolean leader;
        synchronized (lock) {
            Entry kept = entries.get(key);
            if (kept != null && !expired(kept)) {
                return kept.answer();
            }
            if (kept != null) {
                drop(key, kept);
            }
            flight = flights.get(key);
            leader = flight == null;
            if (leader) {
                flight = new Flight(Deadline.after(ticker, limits.fetchTimeout()));
                flights.put(key, flight);
            } else if (!waiters.tryEnter(WaiterBudget.Kind.FOLLOWER)) {
                return ArtAnswer.BUSY;
            }
        }
        return leader ? lead(key, flight, loader) : follow(flight);
    }

    /**
     * How many requests are waiting for a fetch another request leads. A test hook.
     *
     * @return the number of followers
     */
    int followers() {
        return waiters.followers();
    }

    /**
     * How many answers are kept. A test hook.
     *
     * @return the number of entries
     */
    int size() {
        synchronized (lock) {
            return entries.size();
        }
    }

    /**
     * How many bytes of image are kept. A test hook.
     *
     * @return the total size
     */
    long bytes() {
        synchronized (lock) {
            return bytes;
        }
    }

    private ArtAnswer lead(Key key, Flight flight, Function<Deadline, ArtAnswer> loader) {
        ArtAnswer answer;
        try {
            answer = loader.apply(flight.deadline);
        } catch (RuntimeException | Error failure) {
            synchronized (lock) {
                flights.remove(key);
            }
            flight.future.completeExceptionally(failure);
            throw failure;
        }
        synchronized (lock) {
            flights.remove(key);
            keep(key, answer);
        }
        flight.future.complete(answer);
        return answer;
    }

    private ArtAnswer follow(Flight flight) {
        try {
            long wait = Math.max(0, flight.deadline.remainingNanos()) + grace.toNanos();
            return flight.future.get(wait, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            return ArtAnswer.TIMED_OUT;
        } catch (ExecutionException e) {
            throw new IllegalStateException("The art fetch this request waited for failed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ArtAnswer.BUSY;
        } finally {
            waiters.leave(WaiterBudget.Kind.FOLLOWER);
        }
    }

    /** How long an answer is kept, or null if it never is (offline, busy and a source that has gone). */
    private Duration ttlOf(ArtAnswer answer) {
        if (answer instanceof ArtAnswer.Image) {
            return limits.imageTtl();
        }
        if (answer instanceof ArtAnswer.NoArt) {
            return limits.noArtTtl();
        }
        if (answer instanceof ArtAnswer.TimedOut || answer instanceof ArtAnswer.DeviceError) {
            return limits.timeoutTtl();
        }
        return null;
    }

    private void keep(Key key, ArtAnswer answer) {
        Duration ttl = ttlOf(answer);
        if (ttl == null) {
            return;
        }
        long size = answer instanceof ArtAnswer.Image image ? image.image().size() : 0;
        // A key that has an entry never leads a fetch (an expired entry is dropped first), so nothing is replaced.
        entries.put(key, new Entry(answer, ticker.getAsLong() + ttl.toNanos(), size));
        bytes += size;
        Iterator<Map.Entry<Key, Entry>> eldest = entries.entrySet().iterator();
        while ((entries.size() > limits.entries() || bytes > limits.bytes()) && eldest.hasNext()) {
            bytes -= eldest.next().getValue().size();
            eldest.remove();
        }
    }

    private void drop(Key key, Entry entry) {
        entries.remove(key);
        bytes -= entry.size();
    }

    private boolean expired(Entry entry) {
        return entry.expiresAt() - ticker.getAsLong() <= 0;
    }
}
