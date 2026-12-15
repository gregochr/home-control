package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.upnp.OutsideArtFetcher.OpenSockets;
import org.gregochr.home.sonos.upnp.OutsideArtFetcher.TimedInput;
import org.junit.jupiter.api.Test;

/** The two helpers of the outside fetch that a deadline relies on: the sockets it closes, and the reads it caps. */
class OutsideSocketsTest {

    /** A socket that is never connected: it records its timeout and close, and can fail to close. */
    private static final class FakeSocket extends Socket {

        private final byte[] bytes;
        private final boolean failToClose;
        private final AtomicInteger closes = new AtomicInteger();
        private volatile int timeout = -1;

        FakeSocket(byte[] bytes, boolean failToClose) {
            this.bytes = bytes;
            this.failToClose = failToClose;
        }

        @Override
        public InputStream getInputStream() {
            return new ByteArrayInputStream(bytes);
        }

        @Override
        public void setSoTimeout(int milliseconds) {
            timeout = milliseconds;
        }

        @Override
        public synchronized void close() throws IOException {
            closes.incrementAndGet();
            if (failToClose) {
                throw new IOException("Cannot close");
            }
        }
    }

    private final ManualTicker ticker = new ManualTicker();

    @Test
    void closingClosesEverySocketAddedEvenWhenOneFailsToClose() throws IOException {
        OpenSockets sockets = new OpenSockets();
        FakeSocket first = new FakeSocket(new byte[0], true);
        FakeSocket second = new FakeSocket(new byte[0], false);
        assertThat(sockets.add(first)).isSameAs(first);
        sockets.add(second);

        sockets.close();

        assertThat(first.closes).hasValue(1);
        assertThat(second.closes).hasValue(1);
    }

    @Test
    void aSocketAddedAfterTheCloseIsClosedAtOnceAndRefused() {
        OpenSockets sockets = new OpenSockets();
        sockets.close();
        FakeSocket late = new FakeSocket(new byte[0], false);

        assertThatThrownBy(() -> sockets.add(late)).isInstanceOf(IOException.class);

        assertThat(late.closes).hasValue(1);
    }

    @Test
    void aReadSetsTheSocketTimeoutToTheTimeLeftRoundedUpToAMillisecond() throws IOException {
        FakeSocket socket = new FakeSocket(new byte[] {1, 2, 3}, false);
        Deadline deadline = Deadline.after(ticker, Duration.ofNanos(2_500_000));
        TimedInput in = new TimedInput(socket, deadline);

        assertThat(in.read(new byte[2], 0, 2)).isEqualTo(2);

        assertThat(socket.timeout).isEqualTo(3);
    }

    @Test
    void theTimeoutNeverExceedsWhatASocketTakes() throws IOException {
        FakeSocket socket = new FakeSocket(new byte[] {1}, false);
        TimedInput in = new TimedInput(socket, Deadline.after(ticker, Duration.ofDays(365 * 100L)));

        assertThat(in.read(new byte[1], 0, 1)).isEqualTo(1);

        assertThat(socket.timeout).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void aReadAtOrAfterTheDeadlineFailsWithoutReadingOrSettingATimeout() throws IOException {
        FakeSocket socket = new FakeSocket(new byte[] {1}, false);
        TimedInput in = new TimedInput(socket, Deadline.after(ticker, Duration.ofMillis(5)));
        ticker.advance(Duration.ofMillis(5));

        assertThatThrownBy(() -> in.read(new byte[1], 0, 1)).isInstanceOf(SocketTimeoutException.class);

        assertThat(socket.timeout).isEqualTo(-1);
    }

    @Test
    void aSingleByteReadReturnsTheByteUnsignedAndThenTheEnd() throws IOException {
        FakeSocket socket = new FakeSocket(new byte[] {(byte) 0xFF}, false);
        TimedInput in = new TimedInput(socket, Deadline.after(ticker, Duration.ofSeconds(1)));

        assertThat(in.read()).isEqualTo(0xFF);
        assertThat(in.read()).isEqualTo(-1);
    }
}
