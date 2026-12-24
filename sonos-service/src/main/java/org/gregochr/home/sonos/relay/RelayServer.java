package org.gregochr.home.sonos.relay;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The socket server speakers play from: {@code GET} and {@code HEAD} of {@code /radio/<id>-<version>} only, to allowed
 * addresses only, at most {@link #CONNECTIONS_MOST} at once (docs/STEP-11.md, section 4). An answer has no length
 * and ends with the connection, which the JDK's {@code HttpServer} cannot send; a sweep closes a connection whose
 * request head is late or one of whose writes takes too long. An address not allowed is waited for, a short while and
 * only a few at once, in case it is about to be; a connection turned away is warned of, without its address.
 */
public final class RelayServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RelayServer.class);

    /** The most connections at once. */
    public static final int CONNECTIONS_MOST = 32;
    /** How long a request head may take to arrive. */
    static final Duration HEAD_TIME = Duration.ofSeconds(5);
    /** How long one write may take, all of it. */
    static final Duration WRITE_TIME = Duration.ofSeconds(30);
    /** How long an address that is not allowed is waited for. */
    static final Duration ADMIT_TIME = Duration.ofSeconds(2);
    /** The most connections waiting to be allowed at once; each also has one of the connections' places. */
    static final int WAITING_MOST = 4;
    /** The least time between two warnings of a connection turned away. */
    static final Duration WARN_EVERY = Duration.ofMinutes(1);

    private static final Duration SWEEP_EVERY = Duration.ofMillis(500);
    private static final Duration STOP_WAIT = Duration.ofSeconds(2);

    private final InetSocketAddress bind;
    private final Admission allowed;
    private final Function<String, Optional<Station>> stations;
    private final LongSupplier ticker;
    private final Semaphore room = new Semaphore(CONNECTIONS_MOST);
    private final Semaphore waiting = new Semaphore(WAITING_MOST);
    private final Set<RelayConnection> open;
    private final Set<Thread> threads = ConcurrentHashMap.newKeySet();
    private final CountDownLatch stopping = new CountDownLatch(1);
    private ServerSocket server;
    /** No warning of a connection turned away until this has passed; guarded by this server. */
    private Deadline quiet;

    /**
     * Creates the server; nothing is bound until {@link #start}.
     *
     * @param bind where to listen
     * @param allowed which addresses may connect
     * @param stations the station a path names: given the text after {@code /radio/}, as it was sent
     * @param ticker the monotonic source
     */
    public RelayServer(InetSocketAddress bind, Admission allowed,
            Function<String, Optional<Station>> stations, LongSupplier ticker) {
        this(bind, allowed, stations, ticker, ConcurrentHashMap.newKeySet());
    }

    RelayServer(InetSocketAddress bind, Admission allowed,
            Function<String, Optional<Station>> stations, LongSupplier ticker, Set<RelayConnection> open) {
        this.open = open;
        this.bind = Objects.requireNonNull(bind, "bind");
        this.allowed = Objects.requireNonNull(allowed, "allowed");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.ticker = Objects.requireNonNull(ticker, "ticker");
    }

    /**
     * Binds the port and starts serving.
     *
     * @throws IOException if the port cannot be bound
     */
    public synchronized void start() throws IOException {
        ServerSocket socket = new ServerSocket();
        bind(socket);
        server = socket;
        run("relay-accept", () -> accept(socket));
        run("relay-sweep", this::sweepUntilStopped);
    }

    /** Binds a new socket to the port, closing it if that fails. */
    void bind(ServerSocket socket) throws IOException {
        boolean bound = false;
        try {
            socket.setReuseAddress(true);
            socket.bind(bind);
            bound = true;
        } finally {
            if (!bound) {
                socket.close();
            }
        }
    }

    /** The port listened on; only after {@link #start}. */
    public synchronized int port() {
        return server.getLocalPort();
    }

    /** Stops serving: the port and every connection are closed. */
    @Override
    public void close() {
        stopping.countDown();
        closeServer();
        open.forEach(connection -> connection.end(EndReason.SHUTDOWN));
        Deadline until = Deadline.after(ticker, STOP_WAIT);
        List.copyOf(threads).forEach(thread -> stop(thread, until));
    }

    private static void stop(Thread thread, Deadline until) {
        thread.interrupt();
        try {
            if (!thread.join(until.remaining())) {
                LOG.warn("A relay connection's thread did not stop in time");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private synchronized void closeServer() {
        if (server != null) {
            Quietly.close(server);
        }
    }

    /** Closes every connection that is past its time. */
    void sweep() {
        open.forEach(RelayConnection::expire);
    }

    /** How many connections are open. */
    int connections() {
        return open.size();
    }

    /** How many more connections there is room for. */
    int room() {
        return room.availablePermits();
    }

    private static void log(RuntimeException fault) {
        // Only its type: its text could hold anything.
        LOG.warn("A relay connection failed unexpectedly: {}", fault.getClass().getSimpleName());
    }

    private boolean mayConnect(Socket client) {
        try {
            return allowed.now(client.getInetAddress());
        } catch (RuntimeException e) {
            log(e);
            return false;
        }
    }

    private void run(String name, Runnable task) {
        Thread thread = Thread.ofVirtual().name(name).unstarted(() -> {
            try {
                task.run();
            } finally {
                threads.remove(Thread.currentThread());
            }
        });
        threads.add(thread);
        thread.start();
    }

    private void sweepUntilStopped() {
        try {
            while (!stopping.await(SWEEP_EVERY.toNanos(), TimeUnit.NANOSECONDS)) {
                sweep();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void accept(ServerSocket socket) {
        while (!socket.isClosed()) {
            try {
                admit(socket.accept());
            } catch (IOException e) {
                // A failed accept ends the loop only if the server is closed; one that keeps failing must not spin.
                pauseAfterFailedAccept();
            }
        }
    }

    private static void pauseAfterFailedAccept() {
        try {
            Thread.sleep(SWEEP_EVERY);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void admit(Socket client) {
        boolean known = mayConnect(client);
        if (!room.tryAcquire()) {
            turnAway(client, known ? "no room" : "unknown speaker");
        } else if (known) {
            RelayConnection connection = listed(client);
            run("relay-listener", () -> serve(connection));
            endIfStopping(connection);
        } else if (waiting.tryAcquire()) {
            run("relay-waiting", () -> await(client));
        } else {
            room.release();
            turnAway(client, "unknown speaker");
        }
    }

    /** A connection that has its place, listed as open. */
    private RelayConnection listed(Socket client) {
        RelayConnection connection = new RelayConnection(client, stations, ticker);
        open.add(connection);
        return connection;
    }

    /** Shutdown ends what is listed; one listed after it looked is ended here. */
    private void endIfStopping(RelayConnection connection) {
        if (stopping.getCount() == 0) {
            connection.end(EndReason.SHUTDOWN);
        }
    }

    private void serve(RelayConnection connection) {
        try {
            connection.serve();
        } catch (RuntimeException e) {
            log(e);
        } finally {
            // In this order: whoever sees the connection gone finds room for the next.
            room.release();
            open.remove(connection);
        }
    }

    /** Waits, on the connection's own thread, for its address to be allowed; shutdown interrupts it. */
    private void await(Socket client) {
        boolean admitted = false;
        try {
            // A thread started as shutdown looked for the threads is not interrupted, and must not wait.
            admitted = stopping.getCount() > 0
                && allowed.soon(client.getInetAddress(), Deadline.after(ticker, ADMIT_TIME));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log(e);
        } finally {
            waiting.release();
            if (!admitted) {
                room.release();
                if (stopping.getCount() > 0) {
                    turnAway(client, "unknown speaker");
                } else {
                    Quietly.close(client);
                }
            }
        }
        if (admitted) {
            RelayConnection connection = listed(client);
            endIfStopping(connection);
            serve(connection);
        }
    }

    /** Warns, then closes: whoever sees the connection closed finds the warning made. */
    private void turnAway(Socket client, String reason) {
        synchronized (this) {
            if (quiet == null || quiet.hasPassed()) {
                quiet = Deadline.after(ticker, WARN_EVERY);
                LOG.warn("A connection to the relay was turned away: {}", reason);
            }
        }
        Quietly.close(client);
    }
}
