package org.gregochr.home.sonos.upnp;

import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.time.Duration;

import org.gregochr.home.sonos.relay.Upstream;

/** An open answer from a station. Closing the plain socket first ends a read blocked in another thread. */
final class StationStream implements Upstream.Stream {

    private final Socket plain;
    private final Socket talking;
    private final InputStream in;
    private final StationHead head;
    private final int metadataInterval;

    StationStream(Socket plain, Socket talking, InputStream in, StationHead head) throws IOException {
        this.plain = plain;
        this.talking = talking;
        this.in = in;
        this.head = head;
        this.metadataInterval = head.metadataInterval();
    }

    @Override
    public int status() {
        return head.status();
    }

    @Override
    public String contentType() {
        return head.header("content-type");
    }

    @Override
    public boolean hasLength() {
        return head.header("content-length") != null;
    }

    @Override
    public int metadataInterval() {
        return metadataInterval;
    }

    String location() {
        return head.header("location");
    }

    @Override
    public int read(byte[] into, Duration timeout) throws IOException {
        try {
            talking.setSoTimeout((int) Math.clamp(timeout.toMillis(), 1, Integer.MAX_VALUE));
            return in.read(into);
        } catch (SocketTimeoutException e) {
            throw new SocketTimeoutException("The station went silent: " + e.getClass().getSimpleName());
        } catch (IOException e) {
            throw new IOException("The station's connection failed: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void close() {
        close(plain);
        close(talking);
    }

    static void close(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // Closing cannot be retried and nothing depends on it.
        }
    }

    @Override
    public String toString() {
        return "StationStream[redacted]";
    }
}
