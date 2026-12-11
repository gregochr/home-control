package org.gregochr.home.sonos.art;

import java.time.Duration;
import java.util.Objects;

/**
 * Every bound on the art fetch (STEP-8, "Cache and concurrency"), in one place so a test can shrink them.
 *
 * @param slotWait how long a request waits for a fetch slot before it answers {@code busy} (500 ms)
 * @param fetchTimeout how long one fetch may take once it has its slot (3 s)
 * @param slots how many fetches may run at once (4)
 * @param slotsPerPlayer how many fetches may run against one speaker at once (1)
 * @param waiters how many requests may wait at once, for a slot or for a fetch already running (16)
 * @param entries how many answers the cache holds (64)
 * @param bytes how many bytes of image the cache holds (16 MiB)
 * @param imageTtl how long an accepted image is kept (10 min)
 * @param noArtTtl how long a "no art" is kept (60 s)
 * @param timeoutTtl how long a timeout is kept (10 s)
 */
public record ArtLimits(Duration slotWait, Duration fetchTimeout, int slots, int slotsPerPlayer, int waiters,
                        int entries, long bytes, Duration imageTtl, Duration noArtTtl, Duration timeoutTtl) {

    private static final int MEBIBYTE = 1024 * 1024;

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a duration is null
     * @throws IllegalArgumentException if a count or a size is not positive
     */
    public ArtLimits {
        Objects.requireNonNull(slotWait, "slotWait");
        Objects.requireNonNull(fetchTimeout, "fetchTimeout");
        Objects.requireNonNull(imageTtl, "imageTtl");
        Objects.requireNonNull(noArtTtl, "noArtTtl");
        Objects.requireNonNull(timeoutTtl, "timeoutTtl");
        if (slots < 1 || slotsPerPlayer < 1 || waiters < 1 || entries < 1 || bytes < 1) {
            throw new IllegalArgumentException("Every count and size must be positive");
        }
    }

    /**
     * The limits the service runs with.
     *
     * @return four fetches at once and one per speaker, a 500 ms wait for a slot, a 3 s fetch, 16 waiters, and a
     *     cache of 64 answers and 16 MiB that keeps an image 10 min, no art 60 s and a timeout 10 s
     */
    public static ArtLimits production() {
        return new ArtLimits(Duration.ofMillis(500), Duration.ofSeconds(3), 4, 1, 16, 64, 16L * MEBIBYTE,
            Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
    }
}
