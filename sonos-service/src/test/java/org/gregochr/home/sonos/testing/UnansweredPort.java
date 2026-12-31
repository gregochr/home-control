package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.List;

/**
 * A loopback port that answers no connect, as a speaker that has lost power does: nothing accepts on it and its
 * queue of connections is full, so the kernel drops each further one and a caller's connect times out.
 */
public final class UnansweredPort implements AutoCloseable {

    /** A connect over loopback is the kernel's alone, so one unanswered this long found the queue full. */
    private static final int FULL_AFTER_MILLIS = 1_000;
    private static final int MOST_QUEUED = 16;

    private final ServerSocket server;
    private final List<Socket> queued = new ArrayList<>();

    private UnansweredPort(ServerSocket server) {
        this.server = server;
    }

    /** Opens it on {@code number}, as when the speaker that was there has gone. */
    public static UnansweredPort on(int number) {
        try {
            ServerSocket server = new ServerSocket();
            server.setReuseAddress(true);
            server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), number), 1);
            UnansweredPort port = new UnansweredPort(server);
            port.fill();
            return port;
        } catch (IOException e) {
            throw new IllegalStateException("The port could not be opened", e);
        }
    }

    public int port() {
        return server.getLocalPort();
    }

    private void fill() throws IOException {
        InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), port());
        while (queued.size() < MOST_QUEUED) {
            Socket socket = new Socket();
            queued.add(socket);
            try {
                socket.connect(address, FULL_AFTER_MILLIS);
            } catch (SocketTimeoutException full) {
                return;
            }
        }
        throw new IllegalStateException("The queue of connections never filled");
    }

    @Override
    public void close() {
        try {
            for (Socket socket : queued) {
                socket.close();
            }
            server.close();
        } catch (IOException e) {
            throw new IllegalStateException("The port could not be closed", e);
        }
    }
}
