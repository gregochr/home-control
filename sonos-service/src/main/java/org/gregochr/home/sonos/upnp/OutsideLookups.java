package org.gregochr.home.sonos.upnp;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.OutsideHost;

/**
 * Resolves an outside art host and judges every address it returns (ADR-0032), so the connection can be pinned to
 * one checked address and the name never resolved again for that request. The name is asked once per hop: a redirect
 * the art layer follows (ADR-0034) is a new request with a new lookup, whose answers are judged again, and the JDK's
 * positive DNS cache (about 30 s) usually serves it.
 *
 * <ul>
 *   <li>The name asked for is {@code host + "."}, a fully qualified name, so a search domain is never appended.
 *       The name still goes to the system resolver, which may be a LAN or tailnet one: a trailing dot hides nothing.
 *   <li>No answer, more than 16 answers, or any one address that is not public, or is the host's own or on one of
 *       its links, refuses the whole name. The good ones are never kept.
 *   <li>The first allowed address is pinned, IPv4 first.
 *   <li>Lookups run on a dedicated pool of at most 4 threads, with at most 4 outstanding at once: a fifth is
 *       {@link Lookup.Busy}. The wait is bounded by the caller's deadline; an abandoned lookup keeps its thread
 *       until the resolver gives up, and its permit is released by the task itself when it is done or cancelled. So a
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

            /**
             * Hides the address, which is an art host's.
             *
             * @return the type's name only
             */
            @Override
            public String toString() {
                return "Pinned[redacted]";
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
    private final ExecutorService pool;

    /**
     * Creates the lookups.
     *
     * @param resolver the resolver
     * @param local the host's own addresses and links
     */
    public OutsideLookups(NameResolver resolver, LocalAddresses local) {
        this(resolver, local, LookupPool.create(THREADS));
    }

    /**
     * Creates the lookups over a given executor. Only tests use it, to hold a task before it runs.
     *
     * @param resolver the resolver
     * @param local the host's own addresses and links
     * @param pool where the lookups run; shut down with the lookups
     */
    OutsideLookups(NameResolver resolver, LocalAddresses local, ExecutorService pool) {
        this.resolver = Objects.requireNonNull(resolver, "resolver");
        this.local = Objects.requireNonNull(local, "local");
        this.pool = Objects.requireNonNull(pool, "pool");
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
        PermitTask task = new PermitTask(host);
        try {
            pool.execute(task);
        } catch (RejectedExecutionException e) {
            permits.release();
            return new Lookup.Busy();
        }
        return await(task, deadline);
    }

    private static Lookup await(Future<Lookup> task, Deadline deadline) {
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
        } catch (CancellationException e) {
            // The lookups were closed while this one was still queued.
            return new Lookup.Busy();
        }
    }

    /** A lookup that gives its permit back when it is over, however: finished, failed or cancelled unrun. */
    private final class PermitTask extends FutureTask<Lookup> {

        PermitTask(OutsideHost host) {
            super(() -> resolve(host));
        }

        @Override
        protected void done() {
            permits.release();
        }
    }

    /**
     * The resolver. A test hook, for the production wiring test.
     *
     * @return the resolver
     */
    NameResolver resolver() {
        return resolver;
    }

    /**
     * The host's own addresses and links. A test hook, for the production wiring test.
     *
     * @return the check
     */
    LocalAddresses local() {
        return local;
    }

    /**
     * The permits free now.
     *
     * @return the number of lookups that could start
     */
    int availablePermits() {
        return permits.availablePermits();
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
            return new Lookup.Pinned(InetAddress.getByAddress(first.getAddress()));
        } catch (UnknownHostException | RuntimeException e) {
            // Nothing the resolver said is kept. Anything else is caught by the FutureTask, so nothing reaches
            // the thread's uncaught-exception handler (stderr).
            return new Lookup.NoArt();
        }
    }

    @Override
    public void close() {
        for (Runnable queued : pool.shutdownNow()) {
            if (queued instanceof Future<?> future) {
                future.cancel(false);
            }
        }
    }
}
