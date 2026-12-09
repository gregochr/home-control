package org.gregochr.home.deck.config;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.time.Deadline;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.AbstractBufferingClientHttpRequest;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;

/**
 * A {@link ClientHttpRequestFactory} whose requests run through the platform's {@link DeadlineExchange} (STEP-5 5b,
 * "The HTTP call"): one attempt, one overall deadline that covers the body too, a body capped at 4 KiB, on a JDK
 * {@link HttpClient} pinned to HTTP/1.1 (so no {@code Upgrade: h2c} on plain http) and a named virtual-thread
 * executor. {@code RestClient}'s own factories cannot give an overall deadline.
 *
 * <p>The deadline is the request attribute {@link #DEADLINE} when the caller gives one, else the factory's default
 * measured from the moment the request runs, on the monotonic ticker. A failure becomes an {@link IOException} that
 * names its kind and never the URL ({@link HttpTimeoutException} for a timeout); an interrupt keeps the thread's
 * interrupt flag and becomes an {@link InterruptedIOException}.
 */
final class DeadlineRequestFactory implements ClientHttpRequestFactory, AutoCloseable {

    /** The request attribute that carries the {@link Deadline} of one exchange. */
    static final String DEADLINE = "home.deck.deadline";

    private static final long MAX_BODY_BYTES = 4_096L;
    /** Headers the JDK client refuses to have set (it writes them itself). */
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host",
        "upgrade");

    private final ExecutorService executor;
    private final HttpClient client;
    private final DeadlineExchange exchange;
    private final LongSupplier ticker;
    private final Duration defaultDeadline;

    DeadlineRequestFactory(Clock clock, LongSupplier ticker, Duration connectTimeout, Duration defaultDeadline) {
        this.executor = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("deck-http-companion-", 0)
            .factory());
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout)
            .executor(executor).build();
        this.exchange = new DeadlineExchange(client, clock, MAX_BODY_BYTES);
        this.ticker = ticker;
        this.defaultDeadline = defaultDeadline;
    }

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod method) {
        return new Request(uri, method);
    }

    /** Closes every connection the client holds and stops the executor. */
    @Override
    public void close() {
        client.shutdownNow();
        executor.shutdownNow();
    }

    private final class Request extends AbstractBufferingClientHttpRequest {

        private final URI uri;
        private final HttpMethod method;

        Request(URI uri, HttpMethod method) {
            this.uri = uri;
            this.method = method;
        }

        @Override
        public HttpMethod getMethod() {
            return method;
        }

        @Override
        public URI getURI() {
            return uri;
        }

        @Override
        protected ClientHttpResponse executeInternal(HttpHeaders headers, byte[] body) throws IOException {
            Deadline deadline = getAttributes().get(DEADLINE) instanceof Deadline given ? given
                : Deadline.after(ticker, defaultDeadline);
            HttpRequest.Builder request = HttpRequest.newBuilder(uri)
                .method(method.name(), HttpRequest.BodyPublishers.ofByteArray(body));
            headers.forEach((name, values) -> {
                if (!RESTRICTED.contains(name.toLowerCase(Locale.ROOT))) {
                    values.forEach(value -> request.header(name, value));
                }
            });
            Exchange result;
            try {
                result = exchange.send(request, deadline);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("the exchange with Companion was interrupted");
            }
            return switch (result) {
                case Exchange.Answered answered -> new Response(answered);
                case Exchange.TooLarge _ -> throw new DeadlineFailure("too-large");
                case Exchange.Failed failed -> throw new DeadlineFailure(
                    failed.kind().name().toLowerCase(Locale.ROOT).replace('_', '-'));
                case Exchange.TimedOut _ -> throw new HttpTimeoutException("the exchange with Companion timed out");
            };
        }
    }

    /** The answer: status, headers and the whole (capped) body. */
    private static final class Response implements ClientHttpResponse {

        private final int status;
        private final HttpHeaders headers = new HttpHeaders();
        private final byte[] body;

        Response(Exchange.Answered answered) {
            this.status = answered.status();
            this.body = answered.body();
            answered.headers().map().forEach(headers::addAll);
        }

        @Override
        public HttpStatusCode getStatusCode() {
            return HttpStatusCode.valueOf(status);
        }

        @Override
        public String getStatusText() {
            return "";
        }

        @Override
        public HttpHeaders getHeaders() {
            return headers;
        }

        @Override
        public InputStream getBody() {
            return new ByteArrayInputStream(body);
        }

        @Override
        public void close() {
            // Nothing to release: the whole body is already in memory.
        }
    }
}
