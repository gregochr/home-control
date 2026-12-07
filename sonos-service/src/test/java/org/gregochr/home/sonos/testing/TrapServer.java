package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;

/**
 * A listening socket on {@code 127.0.0.1:0} that no test ever talks to. An attack document points its external
 * references at {@link #url()}; if a parser fetched one, the connection would already be queued here (a loopback
 * connect completes in the kernel), so {@link #sawConnection()} is a deterministic check. It never sleeps: the
 * one-millisecond accept timeout only ends the wait when nothing is queued.
 */
public final class TrapServer implements AutoCloseable {

    private final ServerSocket socket;

    /** Opens the trap. */
    public TrapServer() throws IOException {
        socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
        socket.setSoTimeout(1);
    }

    /** The address an attack should point at. */
    public String url() {
        return "http://" + socket.getInetAddress().getHostAddress() + ":" + socket.getLocalPort() + "/trap";
    }

    /** Whether anything connected since the trap opened. */
    public boolean sawConnection() throws IOException {
        try (Socket connection = socket.accept()) {
            return connection != null;
        } catch (SocketTimeoutException e) {
            return false;
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}
