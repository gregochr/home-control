package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

/** The real client against a server on this machine. */
class HttpAppleTransportTest {

    private final HttpAppleTransport transport = new HttpAppleTransport();
    private final List<String> paths = new CopyOnWriteArrayList<>();
    private final CountDownLatch stall = new CountDownLatch(1);
    private HttpServer server;

    @BeforeEach
    void serve() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            paths.add(path);
            switch (path) {
                case "/redirect" -> {
                    exchange.getResponseHeaders().add("Location", "/elsewhere");
                    exchange.sendResponseHeaders(302, -1);
                }
                case "/large" -> {
                    exchange.sendResponseHeaders(200, 0);
                    try (OutputStream body = exchange.getResponseBody()) {
                        body.write(new byte[(int) HttpAppleTransport.MAX_BODY_BYTES + 1]);
                    }
                }
                case "/stall" -> {
                    exchange.sendResponseHeaders(200, 0);
                    exchange.getResponseBody().flush();
                    awaitStall();
                }
                default -> {
                    byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                }
            }
            exchange.close();
        });
        server.setExecutor(task -> Thread.ofVirtual().start(task));
        server.start();
    }

    @AfterEach
    void stop() {
        stall.countDown();
        transport.close();
        server.stop(0);
    }

    private void awaitStall() {
        try {
            stall.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Exchange get(String path, Duration limit) throws InterruptedException {
        return transport.get(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + path), limit);
    }

    @Test
    void anAnswerComesBack() throws Exception {
        assertThat(get("/ok", TestPatience.NETWORK)).isInstanceOfSatisfying(Exchange.Answered.class,
            answered -> assertThat(new String(answered.body(), StandardCharsets.UTF_8)).isEqualTo("{}"));
    }

    @Test
    void aRedirectIsNotFollowed() throws Exception {
        assertThat(get("/redirect", TestPatience.NETWORK)).isInstanceOfSatisfying(Exchange.Answered.class,
            answered -> assertThat(answered.status()).isEqualTo(302));
        assertThat(paths).containsExactly("/redirect");
    }

    @Test
    void aBodyOverAMegabyteIsCutOff() throws Exception {
        assertThat(get("/large", TestPatience.NETWORK)).isInstanceOf(Exchange.TooLarge.class);
    }

    @Test
    void aBodyThatNeverEndsRunsOutOfTime() throws Exception {
        assertThat(get("/stall", Duration.ofMillis(300))).isInstanceOf(Exchange.TimedOut.class);
    }

    @Test
    void noProxyIsUsedAndNoRedirectAllowed() {
        assertThat(transport.client().followRedirects()).isEqualTo(HttpClient.Redirect.NEVER);
        assertThat(transport.client().proxy()).containsSame(HttpClient.Builder.NO_PROXY);
    }

    @Test
    void closingShutsTheClientDown() throws Exception {
        transport.close();

        assertThat(transport.client().awaitTermination(TestPatience.PATIENCE)).isTrue();
    }
}
