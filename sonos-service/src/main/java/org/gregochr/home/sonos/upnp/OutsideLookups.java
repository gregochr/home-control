package org.gregochr.home.sonos.upnp;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.OutsideHost;

/**
 * Resolves an outside art host and judges every address it returns (ADR-0032), so the connection can be pinned to
 * one checked address and the name never resolved again for that fetch.
 *
 * <ul>
 *   <li>The name asked for is {@code host + "."}, a fully qualified name, so the resolver never appends a search
 *       domain and never leaks the name to a LAN or tailnet resolver.
 *   <li>No answer, more than 16 answers, or any one address that is not public, or is the host's own or on one of
 *       its links, refuses the whole name. The good ones are never kept.
 *   <li>The first allowed address is pinned, IPv4 first.
 *   <li>Lookups run on a dedicated pool of at most 4 threads, with at most 4 outstanding at once: a fifth is
 *       {@link Lookup.Busy}. The wait is bounded by the caller's deadline; an abandoned lookup keeps its thread
 *       until the resolver gives up, and its permit is released by the task itself, in a {@code finally}. So a
 *       resolver that never answers cannot hold anything else, and speaker art never waits on this pool.
 *   <li>Every throwable is caught inside the task. Nothing a resolver says (a name, an address, a message) is kept
 *       or logged.
 * </ul>
 */
public final class OutsideLookups implements AutoCloseable {

    /** The most outstanding lookups, and the pool size. */
    public static final int THREADS = 4;

    private static final int MAX_ANSWERS = 16;

    /** The resolver seam: production asks the system resolver, a test answers from a table. */
    @FunctionalInterface
    public interface NameResolver {

        /**
         * Resolves a fully qualified name.
         *
         * @param name the name, with its trailing dot
         * @return every address, in the resolver's order
         * @throws UnknownHostException if there is no answer
         */
        InetAddress[] resolve(String name) throws UnknownHostException;
    }

    /** What a lookup came to. */
    public sealed interface Lookup {

        /**
         * Every address was allowed; the connection is to go to this one.
         *
         * @param address the pinned address
         */
        record Pinned(InetAddress address) implements Lookup {

            /**
             * Checks the address.
             *
             * @throws NullPointerException if the address is null
             */
            public Pinned {
                Objects.requireNonNull(address, "address");
            }
        }

        /** No answer, too many, or an address that is not allowed. */
        record NoArt() implements Lookup {
        }

        /** The lookup pool is full. */
        record Busy() implements Lookup {
        }

        /** The deadline passed before the resolver answered. */
        record TimedOut() implements Lookup {
        }

        /** The waiting thread was interrupted. */
        record Interrupted() implements Lookup {
        }
    }

    private final NameResolver resolver;
    private final LocalAddresses local;
    private final Semaphore permits = new Semaphore(THREADS);
    private final ThreadPoolExecutor pool;

    /**
     * Creates the lookups.
     *
     * @param resolver the resolver
     * @param local the host's own addresses and links
     */
    public OutsideLookups(NameResolver resolver, LocalAddresses local) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.local = Objects.requireNonNull(local, "local");
        AtomicInteger numbers = new AtomicInteger();
        this.pool = new ThreadPoolExecutor(THREADS, THREADS, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
            task -> {
                Thread thread = new Thread(task, "outside-lookup-" + numbers.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            });
    }

    /**
     * Creates the production lookups: the system resolver and the host's real interfaces.
     *
     * @return the lookups
     */
    public static OutsideLookups production() {
        return new OutsideLookups(InetAddress::getAllByName, LocalAddresses.ofInterfaces());
    }

    /**
     * Resolves a host and judges its addresses.
     *
     * @param host the host
     * @param deadline when the lookup must be over
     * @return what came of it; never throws
     */
    public Lookup lookup(OutsideHost host, Deadline deadline) {
        if (deadline.hasPassed()) {
            return new Lookup.TimedOut();
        }
        if (!permits.tryAcquire()) {
            return new Lookup.Busy();
        }
        FutureTask<Lookup> task = new FutureTask<>(() -> resolve(host));
        try {
            pool.execute(() -> {
                try {
                    task.run();
                } finally {
                    permits.release();
                }
            });
        } catch (RejectedExecutionException e) {
            permits.release();
            return new Lookup.Busy();
        }
        return await(task, deadline);
    }

    private static Lookup await(FutureTask<Lookup> task, Deadline deadline) {
        try {
            return task.get(deadline.remainingNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            // Not cancelled: the task keeps its thread and releases its own permit when the resolver gives up.
            return new Lookup.TimedOut();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Lookup.Interrupted();
        } catch (ExecutionException e) {
            return new Lookup.NoArt();
        }
    }

    private Lookup resolve(OutsideHost host) {
        try {
            InetAddress[] answers = resolver.resolve(host.name() + ".");
            if (answers == null || answers.length == 0 || answers.length > MAX_ANSWERS) {
                return new Lookup.NoArt();
            }
            InetAddress first = null;
            for (InetAddress answer : answers) {
                if (!PublicAddresses.isPublic(answer) || local.refuses(answer)) {
                    return new Lookup.NoArt();
                }
                if (first == null || !(first instanceof Inet4Address) && answer instanceof Inet4Address) {
                    first = answer;
                }
            }
            return new Lookup.Pinned(first);
        } catch (UnknownHostException | RuntimeException e) {
            // Nothing the resolver said is kept. Anything else is caught by the FutureTask, so nothing reaches
            // the thread's uncaught-exception handler (stderr).
            return new Lookup.NoArt();
        }
    }

    @Override
    public void close() {
        pool.shutdownNow();
    }
}
