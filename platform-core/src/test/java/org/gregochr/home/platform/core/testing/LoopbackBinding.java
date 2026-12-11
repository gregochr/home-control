package org.gregochr.home.platform.core.testing;

import java.io.IOException;
import java.net.BindException;
import java.net.InetAddress;
import java.net.ServerSocket;

/**
 * Proves a server started on a random port for a test listens on loopback and not on the wildcard.
 *
 * <p>On macOS a socket bound to {@code 127.0.0.1} can share a port number with one bound to the wildcard, and a
 * connection to {@code 127.0.0.1:port} goes to the more specific one. A test server on the wildcard can therefore be
 * given a port that another test JVM's loopback listener already holds, and that listener then receives the test's
 * requests and never answers them. Bound to loopback, the kernel sees the clash and hands out another port. Each
 * module's {@code application.properties} in its test resources sets {@code server.address=127.0.0.1}; a test that
 * starts a real server calls this to prove the setting reached it.
 */
public final class LoopbackBinding {

    private static final InetAddress IPV4_LOOPBACK = InetAddress.ofLiteral("127.0.0.1");

    private LoopbackBinding() {
    }

    /**
     * Fails unless something already listens on {@code 127.0.0.1} at the port, which is the case when the server
     * that holds the port is bound to loopback (a wildcard bind on macOS leaves the loopback address free).
     *
     * @param port the port a test server was given
     */
    public static void assertServerIsBoundToLoopback(int port) {
        try (ServerSocket taken = new ServerSocket(port, 1, IPV4_LOOPBACK)) {
            throw new AssertionError("The server on port " + port + " must listen on 127.0.0.1, not on the wildcard: "
                + taken.getLocalSocketAddress() + " was free");
        } catch (BindException expected) {
            // the loopback address is taken, as it is when the server is bound to it
        } catch (IOException e) {
            throw new AssertionError("Could not probe port " + port, e);
        }
    }
}
