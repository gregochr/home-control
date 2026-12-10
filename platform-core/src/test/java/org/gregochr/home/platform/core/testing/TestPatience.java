package org.gregochr.home.platform.core.testing;

import java.time.Duration;

/**
 * How long a test waits, in real time, for another thread before it gives up, in four values. A passing test never
 * waits for any of them; each only turns a hang into a failure, and the mutation-testing profile sets
 * {@code home.test.patience} (seconds) low so that a mutant that makes a thread hang is killed in seconds.
 *
 * <p>The sort rule for a literal duration in a test: a real wait on real time uses {@link #PATIENCE},
 * {@link #NETWORK} or {@link #READS}; a value handed to the code under test, or a hold in a fake server, uses
 * {@link #SOCKET}; a value on a virtual or manual clock is a domain value and is none of these.
 */
public final class TestPatience {

    /** The patience: the {@code home.test.patience} system property in seconds, default 20. */
    public static final Duration PATIENCE = Duration.ofSeconds(Long.getLong("home.test.patience", 20L));

    /** The same, in seconds, for the APIs that take a count and a unit. */
    public static final long SECONDS = PATIENCE.toSeconds();

    /**
     * The patience for any wait that depends on the JDK HTTP client, a fake server or a thread that does I/O: the
     * patience, but never under 8 seconds. Those run on threads a loaded runner can starve for seconds (the first
     * TLS exchange in a JVM alone can take three), so under the mutation-testing profile it is 8 seconds, more than
     * twice that. A passing test never waits this long.
     */
    public static final Duration NETWORK = network(PATIENCE);

    /** The same, in seconds. */
    public static final long NETWORK_SECONDS = NETWORK.toSeconds();

    /**
     * How long a waiting thread may take to read a ticker a few more times: the patience over ten, but never under 2
     * seconds. The waits it makes go in slices of 1 ms or 50 ms, so a few reads take a few milliseconds; a slice
     * grown to a second would fail this on purpose.
     */
    public static final Duration READS = reads(PATIENCE);

    /**
     * A fixed 20 seconds, never shortened by the mutation-testing profile. It is for a timeout handed to the code
     * under test (a connect timeout, a call limit, a socket timeout) and for how long a fake server holds a
     * connection, which must outlast the test's own wait for the result. PIT's
     * {@code -Dsun.net.httpserver.maxRspTime=5} still cuts the holds of a JDK {@code HttpServer} at 5 seconds, so
     * a test must not rely on a hold lasting longer than that under PIT.
     */
    public static final Duration SOCKET = Duration.ofSeconds(20);

    /** The same, in seconds. */
    public static final long SOCKET_SECONDS = SOCKET.toSeconds();

    private TestPatience() {
    }

    static Duration network(Duration patience) {
        Duration floor = Duration.ofSeconds(8);
        return patience.compareTo(floor) > 0 ? patience : floor;
    }

    static Duration reads(Duration patience) {
        Duration floor = Duration.ofSeconds(2);
        Duration tenth = patience.dividedBy(10);
        return tenth.compareTo(floor) > 0 ? tenth : floor;
    }
}
