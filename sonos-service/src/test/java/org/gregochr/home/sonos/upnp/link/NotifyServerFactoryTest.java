package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Properties;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

class NotifyServerFactoryTest {

    private static final String REQ = "sun.net.httpserver.maxReqTime";
    private static final String RSP = "sun.net.httpserver.maxRspTime";
    private static final String CONNECTIONS = "jdk.httpserver.maxConnections";

    /**
     * How long the server takes to close a client that trickles its headers or stalls its body: the factory's own
     * five second {@code maxReqTime}, which a real wait here must outlast, so it is the floor under the network
     * patience and not part of it.
     */
    private static final Duration CLOSES_AFTER = Duration.ofSeconds(5);

    @Test
    void defaultsAreSetOnlyWhereNothingIsSet() {
        Properties properties = new Properties();
        properties.setProperty(REQ, "9");
        NotifyServerFactory.applyDefaults(properties);
        assertThat(properties.getProperty(REQ)).isEqualTo("9");
        assertThat(properties.getProperty(RSP)).isEqualTo("5");
        assertThat(properties.getProperty(CONNECTIONS)).isEqualTo("64");
    }

    @Test
    void aServerIsCreatedBoundToTheAddressAndNotYetStarted() throws IOException {
        HttpServer server = NotifyServerFactory.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
        try {
            assertThat(server.getAddress().getPort()).isPositive();
        } finally {
            server.stop(0);
        }
    }

    /** Runs a server in a fresh JVM with no limits set by hand, so that only the factory can have set them. */
    private static Process fork() throws IOException {
        Path java = Path.of(System.getProperty("java.home"), "bin", "java");
        return new ProcessBuilder(List.of(java.toString(), "-cp", System.getProperty("java.class.path"),
            Child.class.getName())).redirectErrorStream(true).start();
    }

    private static int portOf(Process process) throws IOException {
        BufferedReader out = new BufferedReader(new InputStreamReader(process.getInputStream(),
            StandardCharsets.UTF_8));
        return Integer.parseInt(out.readLine().trim());
    }

    private static Duration limit() {
        return TestPatience.NETWORK.plus(CLOSES_AFTER);
    }

    private static boolean closedWithin(Socket socket, Duration limit, byte[] first, byte[] drip) throws IOException {
        socket.setSoTimeout(1000);
        OutputStream out = socket.getOutputStream();
        out.write(first);
        out.flush();
        long end = System.nanoTime() + limit.toNanos();
        while (System.nanoTime() < end) {
            try {
                out.write(drip);
                out.flush();
                if (socket.getInputStream().read() == -1) {
                    return true;
                }
            } catch (java.net.SocketTimeoutException e) {
                continue;
            } catch (IOException e) {
                return true;
            }
        }
        return false;
    }

    @Test
    void aClientThatTricklesItsHeadersIsClosedByTheServerTheFactoryMade() throws Exception {
        Process process = fork();
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), portOf(process))) {
            byte[] first = "NOTIFY /notify/x HTTP/1.1\r\nHost: a\r\n".getBytes(StandardCharsets.ISO_8859_1);
            assertThat(closedWithin(socket, limit(), first, "X".getBytes(StandardCharsets.ISO_8859_1)))
                .isTrue();
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void aClientThatStallsItsBodyIsClosedByTheServerTheFactoryMade() throws Exception {
        Process process = fork();
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), portOf(process))) {
            byte[] first = ("NOTIFY /notify/x HTTP/1.1\r\nHost: a\r\nContent-Length: 1000\r\n\r\nabc")
                .getBytes(StandardCharsets.ISO_8859_1);
            assertThat(closedWithin(socket, limit(), first, "d".getBytes(StandardCharsets.ISO_8859_1)))
                .isTrue();
        } finally {
            process.destroyForcibly();
        }
    }

    /** The forked JVM: a server from the factory, whose handler reads the whole body and answers 200. */
    public static final class Child {

        private Child() {
        }

        public static void main(String[] args) throws Exception {
            HttpServer server = NotifyServerFactory.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0));
            server.createContext("/", exchange -> {
                exchange.getRequestBody().readAllBytes();
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            System.out.println(server.getAddress().getPort());
            System.out.flush();
            new java.util.concurrent.CountDownLatch(1).await();
        }
    }
}
