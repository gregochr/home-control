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
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * The art cache and its single flight (STEP-8, "Cache and concurrency").
 *
 * <p>An answer is kept by (source player, art id), so the same reference fetched from another speaker is another
 * entry. At most {@link ArtLimits#entries()} answers and {@link ArtLimits#bytes()} bytes of image are kept, least
 * recently used first out. An image, a no-art and a timeout expire after their own times, all measured on the
 * monotonic ticker, so a step of the wall clock changes nothing; the other answers (offline, busy, an error, a source
 * that has gone) are never kept. One lock guards the maps and no I/O runs under it.
 *
 * <p>Requests for a key that is being fetched share the fetch: the first is its leader and fetches on its own thread,
 * and the rest wait for the leader's answer, each within the leader's deadline. At most {@link ArtLimits#waiters()}
 * followers wait in all; the next one is told {@code busy}. A leader whose load throws completes the flight
 * exceptionally, so its followers fail with it rather than wait.
 */
final class ArtCache {

    /**
     * What an answer is kept under.
     *
     * @param source the speaker the image was asked of
     * @param artId the art's keyed id
     */
    record Key(PlayerId source, String artId) {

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

    private final LongSupplier ticker;
    private final ArtLimits limits;
    private final Object lock = new Object();
    private final LinkedHashMap<Key, Entry> entries = new LinkedHashMap<>(16, 0.75f, true);
    private final Map<Key, Flight> flights = new HashMap<>();
    private long bytes;
    private int followers;

    ArtCache(LongSupplier ticker, ArtLimits limits) {
        this.ticker = ticker;
        this.limits = limits;
    }

    /**
     * Answers from the cache, or from the flight already fetching the key, or by loading.
     *
     * @param key what the answer is kept under
     * @param deadline when a load that this call leads must be over; followers of the flight wait that long
     * @param loader fetches the answer, on this thread, if there is no cached answer and no flight
     * @return the answer
     * @throws IllegalStateException if the flight this call followed failed
     */
    ArtAnswer get(Key key, Deadline deadline, Supplier<ArtAnswer> loader) {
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
                flight = new Flight(deadline);
                flights.put(key, flight);
            } else if (followers >= limits.waiters()) {
                return ArtAnswer.BUSY;
            } else {
                followers++;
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
        synchronized (lock) {
            return followers;
        }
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

    private ArtAnswer lead(Key key, Flight flight, Supplier<ArtAnswer> loader) {
        ArtAnswer answer;
        try {
            answer = loader.get();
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
            return flight.future.get(Math.max(0, flight.deadline.remainingNanos()), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            return ArtAnswer.TIMED_OUT;
        } catch (ExecutionException e) {
            throw new IllegalStateException("The art fetch this request waited for failed", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return ArtAnswer.BUSY;
        } finally {
            synchronized (lock) {
                followers--;
            }
        }
    }

    private void keep(Key key, ArtAnswer answer) {
        Duration ttl = switch (answer) {
            case ArtAnswer.Image _ -> limits.imageTtl();
            case ArtAnswer.NoArt _ -> limits.noArtTtl();
            case ArtAnswer.TimedOut _ -> limits.timeoutTtl();
            default -> null;
        };
        if (ttl == null) {
            return;
        }
        long size = answer instanceof ArtAnswer.Image image ? image.image().size() : 0;
        Entry replaced = entries.put(key, new Entry(answer, ticker.getAsLong() + ttl.toNanos(), size));
        if (replaced != null) {
            bytes -= replaced.size();
        }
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
