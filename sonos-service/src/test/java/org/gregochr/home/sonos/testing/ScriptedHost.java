package org.gregochr.home.sonos.testing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A TCP server on loopback that reads one request head and then plays a script of raw bytes at the client. It speaks
 * no HTTP of its own, so a test can send exactly the framing it wants to see refused. It never touches the network
 * beyond loopback, and closes every connection when it is closed.
 */
public final class ScriptedHost implements AutoCloseable {

    /** What to do with a connection after its request head was read. */
    @FunctionalInterface
    public interface Script {

        /**
         * Plays the script.
         *
         * @param out the client's way in
         * @throws Exception whatever the script runs into; the connection is closed
         */
        void play(OutputStream out) throws Exception;
    }

    /** What to do with a connection after its request head was read, when the script must read from it too. */
    @FunctionalInterface
    public interface ConnectionScript {

        /**
         * Plays the script.
         *
         * @param client the accepted connection; it is closed when the script returns
         * @throws Exception whatever the script runs into; the connection is closed
         */
        void play(Socket client) throws Exception;
    }

    private final ServerSocket server;
    private final ConnectionScript script;
    private final List<String> requests = new CopyOnWriteArrayList<>();
    private final List<Socket> open = new CopyOnWriteArrayList<>();
    private final AtomicInteger connections = new AtomicInteger();

    /**
     * Starts the server.
     *
     * @param script what to do for every connection
     * @throws IOException if loopback cannot be bound
     */
    public ScriptedHost(Script script) throws IOException {
        this(adapt(script));
    }

    /**
     * Starts the server with a script that can read from the connection, as one that waits for the client to close.
     *
     * @param script what to do for every connection
     * @return the server
     * @throws IOException if loopback cannot be bound
     */
    public static ScriptedHost reading(ConnectionScript script) throws IOException {
        return new ScriptedHost(script);
    }

    private static ConnectionScript adapt(Script script) {
        return client -> script.play(client.getOutputStream());
    }

    private ScriptedHost(ConnectionScript script) throws IOException {
        this.server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        this.script = script;
        Thread.ofVirtual().name("scripted-host").start(this::acceptLoop);
    }

    /**
     * A script that writes some bytes and closes.
     *
     * @param bytes the answer
     * @return the script
     */
    public static Script reply(byte[] bytes) {
        return out -> out.write(bytes);
    }

    /**
     * A script that writes text as ISO-8859-1 and closes.
     *
     * @param text the answer
     * @return the script
     */
    public static Script reply(String text) {
        return reply(text.getBytes(StandardCharsets.ISO_8859_1));
    }

    /**
     * The port.
     *
     * @return the port
     */
    public int port() {
        return server.getLocalPort();
    }

    /**
     * The request heads received, each as the exact text up to and including the blank line.
     *
     * @return the heads, in order
     */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    /**
     * How many connections were accepted.
     *
     * @return the count
     */
    public int connections() {
        return connections.get();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket client = server.accept();
                open.add(client);
                connections.incrementAndGet();
                Thread.ofVirtual().name("scripted-connection").start(() -> serve(client));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void serve(Socket client) {
        try (client) {
            requests.add(head(client.getInputStream()));
            script.play(client);
            client.getOutputStream().flush();
        } catch (Exception e) {
            // A script that fails, or a client that went away, ends the connection.
        }
    }

    private static String head(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < 4) {
            int next = in.read();
            if (next < 0) {
                break;
            }
            bytes.write(next);
            matched = next == "\r\n\r\n".charAt(matched) ? matched + 1 : next == '\r' ? 1 : 0;
        }
        return bytes.toString(StandardCharsets.ISO_8859_1);
    }

    @Override
    public void close() throws IOException {
        server.close();
        for (Socket socket : open) {
            socket.close();
        }
    }
}
