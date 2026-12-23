package org.gregochr.home.sonos.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * An upstream that plays a script per connection on the station's own thread, and moves the manual ticker as it goes.
 * Once the scripts run out, a connection parks until it is closed.
 */
final class ScriptedUpstream implements Upstream {

    /** One thing a connection does when it is read. */
    @FunctionalInterface
    interface Step {

        int read(Connection connection, byte[] into, Duration timeout) throws IOException;
    }

    /** A point a test can wait for and then let the station past. */
    static final class Gate {

        private final CountDownLatch reached = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        void awaitReached() {
            await(reached);
        }

        void release() {
            released.countDown();
        }

        private void pass() {
            reached.countDown();
            await(released);
        }

        private static void await(CountDownLatch latch) {
            try {
                assertThat(latch.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).as("gate").isTrue();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /** One connection's answer and what it then does. */
    static final class Connection implements Stream {

        private static final int READ_MOST = 16_384;

        private int status = 200;
        private String type = "audio/aac";
        private boolean length;
        private int metadata;
        private boolean refused;
        private boolean unsuitable;
        private boolean deaf;
        private Gate closing;
        private Gate opening;
        private final Deque<Step> steps = new ArrayDeque<>();
        private final CountDownLatch closed = new CountDownLatch(1);
        private final CountDownLatch parked = new CountDownLatch(1);
        private ScriptedUpstream upstream;

        Connection status(int value) {
            status = value;
            return this;
        }

        Connection type(String value) {
            type = value;
            return this;
        }

        Connection withLength() {
            length = true;
            return this;
        }

        Connection metadata(int interval) {
            metadata = interval;
            return this;
        }

        /** The open fails. */
        Connection refused() {
            refused = true;
            return this;
        }

        /** The open finds an answer that no retry can make usable. */
        Connection unsuitable() {
            unsuitable = true;
            return this;
        }

        /** Once parked, only closing ends the read: an interrupt does not. */
        Connection deaf() {
            deaf = true;
            return this;
        }

        /** Delivers bytes after a silence, unless the read gives up first. */
        Connection after(Duration silence, byte[] bytes) {
            return then((connection, into, timeout) -> {
                if (silence.compareTo(timeout) > 0) {
                    connection.upstream.ticker.advance(timeout);
                    throw new SocketTimeoutException("silent");
                }
                connection.upstream.ticker.advance(silence);
                System.arraycopy(bytes, 0, into, 0, bytes.length);
                return bytes.length;
            });
        }

        /** The open waits here before it answers. */
        Connection openingAt(Gate gate) {
            opening = gate;
            return this;
        }

        Connection closingAt(Gate gate) {
            closing = gate;
            return this;
        }

        Connection then(Step step) {
            steps.add(step);
            return this;
        }

        Connection data(byte[] bytes) {
            return data(bytes, Duration.ZERO);
        }

        /** Delivers bytes, after moving the ticker; more than one read's worth comes in several reads. */
        Connection data(byte[] bytes, Duration after) {
            Duration wait = after;
            for (byte[] part : Frames.chunks(bytes, READ_MOST)) {
                part(part, wait);
                wait = Duration.ZERO;
            }
            return this;
        }

        private void part(byte[] bytes, Duration after) {
            then((connection, into, timeout) -> {
                connection.upstream.ticker.advance(after);
                System.arraycopy(bytes, 0, into, 0, bytes.length);
                return bytes.length;
            });
        }

        Connection chunks(byte[] bytes, int size) {
            Frames.chunks(bytes, size).forEach(this::data);
            return this;
        }

        /** Nothing arrives: the ticker moves by the whole timeout. */
        Connection silence() {
            return then((connection, into, timeout) -> {
                connection.upstream.ticker.advance(timeout);
                throw new SocketTimeoutException("silent");
            });
        }

        Connection end() {
            return then((connection, into, timeout) -> -1);
        }

        Connection gate(Gate gate) {
            return then((connection, into, timeout) -> {
                gate.pass();
                return 0;
            });
        }

        /** Waits until the station has read all of this connection's script and is waiting for more. */
        void awaitParked() {
            Gate.await(parked);
        }

        void awaitClosed() {
            Gate.await(closed);
        }

        boolean isParked() {
            return parked.getCount() == 0;
        }

        boolean isClosed() {
            return closed.getCount() == 0;
        }

        @Override
        public int status() {
            return status;
        }

        @Override
        public String contentType() {
            return type;
        }

        @Override
        public boolean hasLength() {
            return length;
        }

        @Override
        public int metadataInterval() {
            return metadata;
        }

        @Override
        public int read(byte[] into, Duration timeout) throws IOException {
            upstream.timeouts.add(timeout);
            Step step = steps.poll();
            if (step != null) {
                return step.read(this, into, timeout);
            }
            parked.countDown();
            awaitClose();
            throw new IOException("closed");
        }

        private void awaitClose() {
            Deadline patience = Deadline.after(Ticker.system(), TestPatience.SOCKET);
            boolean interrupted = false;
            while (closed.getCount() > 0 && !patience.hasPassed()) {
                try {
                    if (closed.await(patience.remainingNanos(), TimeUnit.NANOSECONDS)) {
                        break;
                    }
                } catch (InterruptedException e) {
                    interrupted = true;
                    if (!deaf) {
                        break;
                    }
                }
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public void close() {
            if (closing != null && closed.getCount() > 0) {
                closing.pass();
            }
            if (closed.getCount() > 0) {
                upstream.open.decrementAndGet();
                closed.countDown();
            }
        }
    }

    private final ManualTicker ticker;
    private final Deque<Connection> scripts = new ArrayDeque<>();
    private final List<Connection> opened = new CopyOnWriteArrayList<>();
    private final List<Long> openTicks = new CopyOnWriteArrayList<>();
    private final List<Duration> timeouts = new CopyOnWriteArrayList<>();
    private final List<StationAddress> addresses = new ArrayList<>();
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger most = new AtomicInteger();

    ScriptedUpstream(ManualTicker ticker) {
        this.ticker = ticker;
    }

    synchronized Connection connection() {
        Connection connection = new Connection();
        connection.upstream = this;
        scripts.add(connection);
        return connection;
    }

    @Override
    public Stream open(StationAddress address, Deadline deadline) throws IOException {
        Connection next = next(address);
        if (next.opening != null) {
            next.opening.pass();
        }
        return next;
    }

    private synchronized Connection next(StationAddress address) throws IOException {
        addresses.add(address);
        openTicks.add(ticker.getAsLong());
        Connection next = scripts.poll();
        if (next == null) {
            next = new Connection();
            next.upstream = this;
        }
        opened.add(next);
        if (next.refused) {
            throw new IOException("refused");
        }
        if (next.unsuitable) {
            throw new UnsuitableException();
        }
        most.accumulateAndGet(open.incrementAndGet(), Math::max);
        return next;
    }

    int opens() {
        return opened.size();
    }

    /** The most connections ever open at once. */
    int mostAtOnce() {
        return most.get();
    }

    List<Long> openTicks() {
        return openTicks;
    }

    List<Duration> timeouts() {
        return timeouts;
    }

    synchronized List<StationAddress> addresses() {
        return List.copyOf(addresses);
    }
}
