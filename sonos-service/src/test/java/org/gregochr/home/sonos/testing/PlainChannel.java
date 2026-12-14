package org.gregochr.home.sonos.testing;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.upnp.OutsideChannel;

/**
 * An {@link OutsideChannel} for tests that keep TLS out: it connects to a loopback port whatever address it is
 * given (and remembers the address and host it was asked for) and "secures" nothing. A test can also make the
 * secure step block, as a handshake that is never answered does.
 */
public final class PlainChannel implements OutsideChannel {

    private final int port;
    private final boolean blockInSecure;
    private final AtomicReference<InetAddress> address = new AtomicReference<>();
    private final AtomicReference<OutsideHost> host = new AtomicReference<>();

    /**
     * Creates a channel to a loopback port.
     *
     * @param port the port
     * @param blockInSecure true if the secure step reads from the socket until it fails, as a stuck handshake does
     */
    public PlainChannel(int port, boolean blockInSecure) {
        this.port = port;
        this.blockInSecure = blockInSecure;
    }

    /**
     * Creates a channel that secures nothing.
     *
     * @param port the loopback port
     * @return the channel
     */
    public static PlainChannel to(int port) {
        return new PlainChannel(port, false);
    }

    /**
     * The address the fetcher asked to connect to.
     *
     * @return the address, or null if it was never asked
     */
    public InetAddress askedAddress() {
        return address.get();
    }

    /**
     * The host the fetcher asked to secure for.
     *
     * @return the host, or null if it was never asked
     */
    public OutsideHost askedHost() {
        return host.get();
    }

    @Override
    public Socket connect(InetAddress wanted, Duration timeout) throws IOException {
        address.set(wanted);
        Socket socket = new Socket();
        socket.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), (int) timeout.toMillis());
        return socket;
    }

    @Override
    public Socket secure(Socket connected, OutsideHost wanted) throws IOException {
        host.set(wanted);
        if (blockInSecure) {
            int ignored = connected.getInputStream().read();
            throw new IOException("Handshake ended " + ignored);
        }
        return connected;
    }
}
