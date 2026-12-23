package org.gregochr.home.sonos.relay;

import java.io.IOException;
import java.net.InetAddress;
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
import java.util.function.Predicate;

import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The socket server speakers play from: {@code GET} and {@code HEAD} of {@code /radio/<id>-<version>} only, to allowed
 * addresses only, at most {@link #CONNECTIONS_MOST} at once (docs/STEP-11.md, section 4). An answer has no length
 * and ends with the connection, which the JDK's {@code HttpServer} cannot send; a sweep closes a connection whose
 * request head is late or one of whose writes takes too long.
 */
public final class RelayServer implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(RelayServer.class);

    /** The most connections at once. */
    public static final int CONNECTIONS_MOST = 32;
    /** How long a request head may take to arrive. */
    static final Duration HEAD_TIME = Duration.ofSeconds(5);
    /** How long one write may take, all of it. */
    static final Duration WRITE_TIME = Duration.ofSeconds(30);

    private static final Duration SWEEP_EVERY = Duration.ofMillis(500);
    private static final Duration STOP_WAIT = Duration.ofSeconds(2);

    private final InetSocketAddress bind;
    private final Predicate<InetAddress> allowed;
    private final Function<String, Optional<Station>> stations;
    private final LongSupplier ticker;
    private final Semaphore room = new Semaphore(CONNECTIONS_MOST);
    private final Set<RelayConnection> open;
    private final Set<Thread> threads = ConcurrentHashMap.newKeySet();
    private final CountDownLatch stopping = new CountDownLatch(1);
    private ServerSocket server;

    /**
     * Creates the server; nothing is bound until {@link #start}.
     *
     * @param bind where to listen
     * @param allowed which addresses may connect
     * @param stations the station a path names: given the text after {@code /radio/}, as it was sent
     * @param ticker the monotonic source
     */
    public RelayServer(InetSocketAddress bind, Predicate<InetAddress> allowed,
            Function<String, Optional<Station>> stations, LongSupplier ticker) {
        this(bind, allowed, stations, ticker, ConcurrentHashMap.newKeySet());
    }

    RelayServer(InetSocketAddress bind, Predicate<InetAddress> allowed,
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
            return allowed.test(client.getInetAddress());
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

    void admit(Socket client) throws IOException {
        if (!mayConnect(client) || !room.tryAcquire()) {
            client.close();
            return;
        }
        RelayConnection connection = new RelayConnection(client, stations, ticker);
        open.add(connection);
        run("relay-listener", () -> {
            try {
                connection.serve();
            } catch (RuntimeException e) {
                log(e);
            } finally {
                // In this order: whoever sees the connection gone finds room for the next.
                room.release();
                open.remove(connection);
            }
        });
        if (stopping.getCount() == 0) {
            connection.end(EndReason.SHUTDOWN);
        }
    }
}
