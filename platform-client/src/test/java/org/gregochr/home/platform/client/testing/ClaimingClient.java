package org.gregochr.home.platform.client.testing;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;

/**
 * An HTTP client for the one race a real server cannot be made to lose on demand: the response headers are handed to
 * the body handler (as the JDK does from its own thread, which is what claims the session) but the response future
 * never completes, so a caller waiting on it can only time out after the claim.
 */
public final class ClaimingClient extends HttpClient {

    private static final int OK = 200;

    private final String contentType;
    private final int status;
    private Runnable onSend;
    private CompletableFuture<?> sent;
    private boolean cancelled;

    /**
     * Makes a client that answers as a service would, without ever completing the future.
     *
     * @param status the status of the answer
     * @param contentType the content type of the answer
     */
    public ClaimingClient(int status, String contentType) {
        this.status = status;
        this.contentType = contentType;
    }

    /**
     * Makes a client that answers 200 with an event stream.
     *
     * @return the client
     */
    public static ClaimingClient eventStream() {
        return new ClaimingClient(OK, "text/event-stream");
    }

    /**
     * Makes a client that never answers, and runs {@code onSend} as the request goes out.
     *
     * @param onSend what happens while the request is being sent
     * @return the client
     */
    public static ClaimingClient silent(Runnable onSend) {
        ClaimingClient client = new ClaimingClient(OK, "text/event-stream");
        client.onSend = onSend;
        return client;
    }

    /**
     * Makes a client whose response future is already cancelled, by nobody the caller knows of.
     *
     * @return the client
     */
    public static ClaimingClient cancelled() {
        ClaimingClient client = silent(() -> { });
        client.cancelled = true;
        return client;
    }

    /**
     * The future of the last request a silent client was given.
     *
     * @return the future
     */
    public CompletableFuture<?> sent() {
        return sent;
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> handler) {
        if (onSend != null) {
            onSend.run();
            CompletableFuture<HttpResponse<T>> never = new CompletableFuture<>();
            sent = never;
            if (cancelled) {
                never.cancel(false);
            }
            return never;
        }
        HttpHeaders headers = HttpHeaders.of(Map.of("Content-Type", List.of(contentType)), (name, value) -> true);
        handler.apply(new HttpResponse.ResponseInfo() {
            @Override
            public int statusCode() {
                return status;
            }

            @Override
            public HttpHeaders headers() {
                return headers;
            }

            @Override
            public Version version() {
                return Version.HTTP_1_1;
            }
        });
        return new CompletableFuture<>();
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request, HttpResponse.BodyHandler<T> handler,
            HttpResponse.PushPromiseHandler<T> pushPromiseHandler) {
        return sendAsync(request, handler);
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) throws IOException {
        throw new IOException("only sendAsync is used");
    }

    @Override
    public Optional<CookieHandler> cookieHandler() {
        return Optional.empty();
    }

    @Override
    public Optional<Duration> connectTimeout() {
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
        try {
            return SSLContext.getDefault();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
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
