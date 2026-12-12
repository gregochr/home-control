package org.gregochr.home.admin.testing;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

import org.gregochr.home.platform.core.testing.TestPatience;

/**
 * Wraps an HTTP client so that a deadline measured by a wait on the future starts only once the response headers have
 * reached the client: a test of a body-phase timeout can then use a short deadline with no race against the headers.
 * Only {@code sendAsync(request, handler)} is used by the code under test; the rest delegates.
 */
public final class HeaderGatedClient extends HttpClient {

    private final HttpClient inner;
    private final CountDownLatch headers = new CountDownLatch(1);

    /**
     * Wraps a client.
     *
     * @param inner the real client
     */
    public HeaderGatedClient(HttpClient inner) {
        this.inner = inner;
    }

    /**
     * Says whether the response headers have reached the client.
     *
     * @return true once a body handler has been given the headers
     */
    public boolean headersReceived() {
        return headers.getCount() == 0;
    }

    /** A future whose timed wait begins after the headers are in. */
    private final class Gated<T> extends CompletableFuture<T> {
        private final CompletableFuture<T> real;

        Gated(CompletableFuture<T> real) {
            this.real = real;
        }

        @Override
        public T get(long timeout, TimeUnit unit) throws InterruptedException, ExecutionException, TimeoutException {
            if (!headers.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("the headers never arrived");
            }
            return super.get(timeout, unit);
        }

        @Override
        public boolean cancel(boolean mayInterrupt) {
            real.cancel(mayInterrupt);
            return super.cancel(mayInterrupt);
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> handler) {
        CompletableFuture<HttpResponse<T>> real = inner.sendAsync(request, info -> {
            headers.countDown();
            return handler.apply(info);
        });
        Gated<HttpResponse<T>> gated = new Gated<>(real);
        real.whenComplete((response, failure) -> {
            if (failure instanceof CancellationException) {
                gated.cancel(false);
            } else if (failure != null) {
                gated.completeExceptionally(failure);
            } else {
                gated.complete(response);
            }
        });
        return gated;
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler,
            HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
        return inner.sendAsync(request, handler, pushPromiseHandler);
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler)
            throws IOException, InterruptedException {
        return inner.send(request, handler);
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return inner.cookieHandler();
    }

    @Override
    public Optional<Duration> connectTimeout() {
        return inner.connectTimeout();
    }

    @Override
    public Redirect followRedirects() {
        return inner.followRedirects();
    }

    @Override
    public Optional<ProxySelector> proxy() {
        return inner.proxy();
    }

    @Override
    public SSLContext sslContext() {
        return inner.sslContext();
    }

    @Override
    public SSLParameters sslParameters() {
        return inner.sslParameters();
    }

    @Override
    public Optional<Authenticator> authenticator() {
        return inner.authenticator();
    }

    @Override
    public Version version() {
        return inner.version();
    }

    @Override
    public Optional<Executor> executor() {
        return inner.executor();
    }
}
