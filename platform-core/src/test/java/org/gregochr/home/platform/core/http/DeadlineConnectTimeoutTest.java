package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import org.junit.jupiter.api.Test;

/**
 * The JDK reports a request timeout that fires before the connection is up as a connect timeout. Whether that is the
 * caller's deadline or an unreachable device depends on which timer can have fired, so it is decided from the numbers
 * and never from a race: these tests give the exchange a client that fails at once, with no network and no waiting.
 */
class DeadlineConnectTimeoutTest {

    private static final Duration LEFT = Duration.ofSeconds(5);

    private final Clock clock = Clock.systemUTC();

    private DeadlineExchange exchangeWith(Optional<Duration> connectTimeout, Exception failure) {
        return new DeadlineExchange(new FailingClient(connectTimeout, failure), clock, 10);
    }

    private Exchange send(DeadlineExchange exchange) throws InterruptedException {
        return exchange.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:9/")), clock.instant().plus(LEFT));
    }

    @Test
    void aConnectTimeoutWhenTheClientHasNoTimeoutOfItsOwnIsTheDeadlinePassing() throws Exception {
        DeadlineExchange exchange = exchangeWith(Optional.empty(), new HttpConnectTimeoutException("connect"));

        assertThat(send(exchange)).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aConnectTimeoutWhenTheClientsOwnIsLongerThanTheTimeLeftIsTheDeadlinePassing() throws Exception {
        DeadlineExchange exchange = exchangeWith(Optional.of(Duration.ofSeconds(20)),
            new HttpConnectTimeoutException("connect"));

        assertThat(send(exchange)).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aConnectTimeoutWhenTheClientsOwnIsAsLongAsTheTimeLeftIsTheDeadlinePassing() throws Exception {
        DeadlineExchange exchange = exchangeWith(Optional.of(LEFT), new HttpConnectTimeoutException("connect"));

        assertThat(send(exchange)).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aConnectTimeoutWhenTheClientsOwnIsShorterThanTheTimeLeftIsAnUnreachableDevice() throws Exception {
        DeadlineExchange exchange = exchangeWith(Optional.of(Duration.ofSeconds(1)),
            new HttpConnectTimeoutException("connect"));

        assertThat(send(exchange)).isInstanceOfSatisfying(Exchange.Failed.class, failed ->
            assertThat(failed.kind()).isEqualTo(FailureKind.NO_ROUTE));
    }

    @Test
    void aConnectTimeoutBuriedInAnotherFailureIsFoundToo() throws Exception {
        DeadlineExchange exchange = exchangeWith(Optional.empty(),
            new java.io.IOException("wrapped", new HttpConnectTimeoutException("connect")));

        assertThat(send(exchange)).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aFailureThatIsNotAConnectTimeoutIsClassifiedAsEverBeforeWhateverTheClientsTimeout() throws Exception {
        DeadlineExchange exchange = exchangeWith(Optional.empty(), new HttpTimeoutException("request"));
        DeadlineExchange refused = exchangeWith(Optional.empty(), new java.net.ConnectException("refused"));

        assertThat(send(exchange)).isEqualTo(new Exchange.TimedOut());
        assertThat(send(refused)).isInstanceOfSatisfying(Exchange.Failed.class, failed ->
            assertThat(failed.kind()).isEqualTo(FailureKind.CONNECT_REFUSED));
    }

    /** A client whose every request fails at once with the given failure. */
    private static final class FailingClient extends HttpClient {
        private final Optional<Duration> connectTimeout;
        private final Exception failure;

        private FailingClient(Optional<Duration> connectTimeout, Exception failure) {
            this.connectTimeout = connectTimeout;
            this.failure = failure;
        }

        @Override
        public Optional<Duration> connectTimeout() {
            return connectTimeout;
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                                                                HttpResponse.BodyHandler<T> handler) {
            return CompletableFuture.failedFuture(failure);
        }

        @Override
        public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
                HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
            return sendAsync(request, handler);
        }

        @Override
        public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
            throw new UnsupportedOperationException("only sendAsync is used");
        }

        @Override
        public Optional<CookieHandler> cookieHandler() {
            return Optional.empty();
        }

        @Override
        public Redirect followRedirects() {
            return Redirect.NEVER;
        }

        @Override
        public Optional<ProxySelector> proxy() {
            return Optional.empty();
        }

        @Override
        public SSLContext sslContext() {
            throw new UnsupportedOperationException("no TLS here");
        }

        @Override
        public SSLParameters sslParameters() {
            return new SSLParameters();
        }

        @Override
        public Optional<Authenticator> authenticator() {
            return Optional.empty();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }

        @Override
        public Optional<Executor> executor() {
            return Optional.empty();
        }
    }
}
