package org.gregochr.home.sonos.upnp;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Fetched;
import org.gregochr.home.sonos.device.OutsideTarget;

/**
 * Fetches one image from an outside host over a pinned connection (ADR-0032). It decides nothing about
 * <em>where</em> it may connect: the caller resolved the name with {@link OutsideLookups}, which checked every
 * address, and passes the one to use. What it does decide is how the exchange is made:
 *
 * <ul>
 *   <li>one task for the connect, handshake, request and response, waited on
 *       like {@code DeadlineExchange}, in short slices against the deadline's own ticker. At the deadline every
 *       socket is closed, which ends any blocked read or
 *       handshake. Each read's timeout is also capped at the time left, never 0, so a host that sends a byte at a
 *       time cannot hold a slot past the deadline;
 *   <li>the request is exactly {@code GET}, {@code Host}, {@code User-Agent}, {@code Accept},
 *       {@code Accept-Encoding: identity} and {@code Connection: close}: no cookies, no {@code Referer}, no
 *       credentials;
 *   <li>the answer is read by {@link OutsideResponses}, with hard bounds; it never follows a redirect itself: a
 *       qualifying 3xx comes back as {@link Fetched.Moved}, for the art layer to check and follow once (ADR-0034);
 *   <li>the image check is the speaker fetch's own ({@code ImageChecks}).
 * </ul>
 *
 * <p>It never logs, and never keeps or reports the host, the path, an address, a header value, a certificate or
 * the message of an exception: a failure is an {@link ArtResult} only.
 */
public final class OutsideArtFetcher implements AutoCloseable {

    private static final long NANOS_PER_MILLI = 1_000_000L;
    private static final long WAIT_SLICE_NANOS = 50 * NANOS_PER_MILLI;

    private final OutsideChannel channel;
    private final Duration connectTimeout;
    private final long maxBodyBytes;
    private final ExecutorService tasks = Executors.newVirtualThreadPerTaskExecutor();

    /**
     * Creates a fetcher.
     *
     * @param channel how to reach a host ({@link OutsideTlsChannel} in production)
     * @param connectTimeout the longest a connect may take (1 s in production)
     * @param maxBodyBytes the most body bytes accepted (1 MiB in production); below {@code Integer.MAX_VALUE}
     */
    public OutsideArtFetcher(OutsideChannel channel, Duration connectTimeout, long maxBodyBytes) {
        this.channel = Objects.requireNonNull(channel, "channel");
        this.connectTimeout = Objects.requireNonNull(connectTimeout, "connectTimeout");
        if (maxBodyBytes <= 0 || maxBodyBytes >= Integer.MAX_VALUE) {
            throw new IllegalArgumentException("maxBodyBytes must be positive and below " + Integer.MAX_VALUE);
        }
        this.maxBodyBytes = maxBodyBytes;
    }

    /**
     * Fetches an image.
     *
     * @param target the host and path
     * @param pinned the address to connect to, which the caller has checked
     * @param deadline when the fetch must be over, the body included
     * @return what came of it; never throws for a failure of the host
     */
    public Fetched fetch(OutsideTarget target, InetAddress pinned, Deadline deadline) {
        if (deadline.hasPassed()) {
            return done(new ArtResult.TimedOut());
        }
        OpenSockets sockets = new OpenSockets();
        Future<Fetched> future;
        try {
            future = tasks.submit(() -> exchange(target, pinned, deadline, sockets));
        } catch (RejectedExecutionException e) {
            // Closed: nothing is opened, and a method that never throws does not start to.
            return done(new ArtResult.Busy());
        }
        try {
            return await(future, deadline);
        } catch (TimeoutException e) {
            sockets.close();
            future.cancel(true);
            return done(new ArtResult.TimedOut());
        } catch (InterruptedException e) {
            sockets.close();
            future.cancel(true);
            Thread.currentThread().interrupt();
            return done(new ArtResult.Interrupted());
        } catch (ExecutionException e) {
            return done(new ArtResult.SpeakerError());
        }
    }

    private static Fetched done(ArtResult result) {
        return new Fetched.Done(result);
    }

    /**
     * Waits for the exchange, in slices, so the deadline is read from its own ticker again after each slice: a
     * deadline that passes on its ticker ends the wait within one slice, whatever the real time that took.
     */
    private static Fetched await(Future<Fetched> future, Deadline deadline)
        throws InterruptedException, ExecutionException, TimeoutException {
        while (true) {
            long left = deadline.remainingNanos();
            try {
                return future.get(Math.max(0, Math.min(left, WAIT_SLICE_NANOS)), TimeUnit.NANOSECONDS);
            } catch (TimeoutException e) {
                if (deadline.hasPassed()) {
                    throw e;
                }
            }
        }
    }

    /**
     * How the fetcher reaches a host. A test hook, for the production wiring test.
     *
     * @return the channel
     */
    OutsideChannel channel() {
        return channel;
    }

    @Override
    public void close() {
        tasks.shutdownNow();
    }

    private Fetched exchange(OutsideTarget target, InetAddress pinned, Deadline deadline, OpenSockets sockets) {
        try {
            Socket connected = sockets.add(channel.connect(pinned, cap(connectTimeout, deadline)));
            Socket secured = sockets.add(channel.secure(connected, target.host()));
            secured.getOutputStream().write(request(target));
            secured.getOutputStream().flush();
            InputStream in = new BufferedInputStream(new TimedInput(secured, deadline));
            return OutsideResponses.read(in, maxBodyBytes);
        } catch (IOException | RuntimeException e) {
            // Class only, and not even that: nothing of the failure is kept or logged. A failure after the
            // deadline is the deadline's.
            return done(deadline.hasPassed() ? new ArtResult.TimedOut() : new ArtResult.SpeakerError());
        } finally {
            sockets.close();
        }
    }

    private static Duration cap(Duration timeout, Deadline deadline) {
        Duration left = deadline.remaining();
        return left.compareTo(timeout) < 0 ? left : timeout;
    }

    private static byte[] request(OutsideTarget target) {
        String text = "GET " + target.path().value() + " HTTP/1.1\r\n"
            + "Host: " + target.host().name() + "\r\n"
            + "User-Agent: home-control\r\n"
            + "Accept: image/jpeg, image/png\r\n"
            + "Accept-Encoding: identity\r\n"
            + "Connection: close\r\n";
        return (text + "\r\n").getBytes(StandardCharsets.US_ASCII);
    }

    /** The sockets of one fetch, so the deadline can close them whichever step is blocked. */
    static final class OpenSockets {

        private final List<Socket> sockets = new ArrayList<>();
        private boolean closed;

        synchronized Socket add(Socket socket) throws IOException {
            if (closed) {
                socket.close();
                throw new IOException("Closed");
            }
            sockets.add(socket);
            return socket;
        }

        synchronized void close() {
            closed = true;
            for (Socket socket : sockets) {
                try {
                    socket.close();
                } catch (IOException e) {
                    // Closing is best effort: the deadline or the end of the exchange is what matters.
                }
            }
        }
    }

    /** A socket's input whose every read waits at most the time left, and never forever. */
    static final class TimedInput extends InputStream {

        private final Socket socket;
        private final InputStream in;
        private final Deadline deadline;

        TimedInput(Socket socket, Deadline deadline) throws IOException {
            this.socket = socket;
            this.in = socket.getInputStream();
            this.deadline = deadline;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            int count = read(one, 0, 1);
            return count < 0 ? -1 : one[0] & 0xFF;
        }

        @Override
        public int read(byte[] buffer, int offset, int length) throws IOException {
            long milliseconds = (deadline.remainingNanos() + NANOS_PER_MILLI - 1) / NANOS_PER_MILLI;
            if (milliseconds <= 0) {
                throw new SocketTimeoutException("Deadline");
            }
            socket.setSoTimeout((int) Math.min(milliseconds, Integer.MAX_VALUE));
            return in.read(buffer, offset, length);
        }
    }
}
