package org.gregochr.home.history.store;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.InstantSource;
import java.util.Objects;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Scheduler;

/**
 * What the store is given: the file, the free-space floor and every source of time, so a test needs no wall clock.
 * Ramp thinning goes by the events' own times, so a replayed burst is thinned as the live stream was.
 *
 * @param file the database file
 * @param minFreeBytes below this many free bytes nothing is written; 0 for no floor, never negative
 * @param freeBytes the free bytes of the file's disk, or less than 0 if they cannot be asked
 * @param clock the time, for {@code received}; never for when a stream was last heard, which is the service's own
 * @param ticker the monotonic ticker, for the once-a-minute and once-an-hour limits
 * @param scheduler interrupts a read that runs past its limit
 * @param connections opens JDBC connections
 */
public record StoreSettings(Path file, long minFreeBytes, LongSupplier freeBytes, InstantSource clock,
        LongSupplier ticker, Scheduler scheduler, ConnectionOpener connections) {

    /** The free-space floor of docs/STEP-13.md unless configured: 5 GB. */
    public static final long MIN_FREE_BYTES = 5L * 1024 * 1024 * 1024;

    /** Refuses a missing part, a negative floor, or a path that a JDBC URL would read as options. */
    public StoreSettings {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(freeBytes, "freeBytes");
        Objects.requireNonNull(clock, "clock");
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(connections, "connections");
        if (minFreeBytes < 0) {
            throw new IllegalArgumentException("The free-space floor must not be negative");
        }
        if (file.toString().indexOf('?') >= 0) {
            throw new IllegalArgumentException("The database's path must not hold a question mark");
        }
    }

    /**
     * The settings of a running app with the 5 GB floor: see {@link #of(Path, long, InstantSource, LongSupplier,
     * Scheduler)}.
     *
     * @param file the database file
     * @param clock the time
     * @param ticker the monotonic ticker
     * @param scheduler the scheduler
     * @return the settings
     */
    public static StoreSettings of(Path file, InstantSource clock, LongSupplier ticker, Scheduler scheduler) {
        return of(file, MIN_FREE_BYTES, clock, ticker, scheduler);
    }

    /**
     * The settings of a running app: the configured floor, the disk's own free space and the driver.
     *
     * @param file the database file
     * @param minFreeBytes the free-space floor, not negative
     * @param clock the time
     * @param ticker the monotonic ticker
     * @param scheduler the scheduler
     * @return the settings
     */
    public static StoreSettings of(Path file, long minFreeBytes, InstantSource clock, LongSupplier ticker,
            Scheduler scheduler) {
        return new StoreSettings(file, minFreeBytes, () -> usableSpace(file), clock, ticker, scheduler,
            DriverManager::getConnection);
    }

    /** A folder that is missing or cannot be asked is not a full disk. */
    private static long usableSpace(Path file) {
        try {
            return Files.getFileStore(file.toAbsolutePath().getParent()).getUsableSpace();
        } catch (IOException e) {
            return -1;
        }
    }
}
