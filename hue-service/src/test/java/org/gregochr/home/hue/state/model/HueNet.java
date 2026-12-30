package org.gregochr.home.hue.state.model;

import java.io.IOException;
import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.ProxySelector;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Flow;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSession;

/** An HTTP client whose every exchange is answered at once by the run, event streams included. */
final class HueNet extends HttpClient {

    /** The status and, for a stream, what takes the open body. */
    record Answer(int status, String body) {
    }

    /** One open event stream: the service's end of it. */
    static final class Stream implements Flow.Subscription {
        final int number;
        HttpResponse.BodySubscriber<?> subscriber;
        boolean cancelled;
        boolean ended;

        Stream(int number) {
            this.number = number;
        }

        boolean open() {
            return !cancelled && !ended;
        }

        @Override
        public void request(long n) {
            // the run pushes when it likes
        }

        @Override
        public void cancel() {
            cancelled = true;
        }

        void push(String data) {
            if (open()) {
                subscriber.onNext(List.of(ByteBuffer.wrap(("id: 1:0\ndata: " + data + "\n\n")
                    .getBytes(StandardCharsets.UTF_8))));
            }
        }

        void end(IOException failure) {
            if (open()) {
                ended = true;
                if (failure == null) {
                    subscriber.onComplete();
                } else {
                    subscriber.onError(failure);
                }
            }
        }
    }

    /** What the network does with a request: an answer, or a failure thrown as {@link Failure}. */
    interface Server {
        Answer request(HttpRequest request);

        /** The stream's request was answered 200; this is its far end. */
        Stream stream();
    }

    static final class Failure extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Failure(IOException cause) {
            super(cause);
        }
    }

    private final Server server;

    HueNet(Server server) {
        this.server = server;
    }

    private record Response<T>(int statusCode, T body, HttpRequest request) implements HttpResponse<T> {
        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(Map.of(), (a, b) -> true);
        }

        @Override
        public Optional<HttpResponse<T>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public java.net.URI uri() {
            return request.uri();
        }

        @Override
        public Version version() {
            return Version.HTTP_1_1;
        }
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> handler) {
        Answer answer;
        try {
            answer = server.request(request);
        } catch (Failure failure) {
            return CompletableFuture.failedFuture(failure.getCause());
        }
        HttpResponse.ResponseInfo info = new HttpResponse.ResponseInfo() {
            @Override
            public int statusCode() {
                return answer.status();
            }

            @Override
            public HttpHeaders headers() {
                return HttpHeaders.of(Map.of(), (a, b) -> true);
            }

            @Override
            public Version version() {
                return Version.HTTP_1_1;
            }
        };
        HttpResponse.BodySubscriber<T> subscriber = handler.apply(info);
        if (request.uri().getPath().startsWith("/eventstream") && answer.status() == 200) {
            Stream stream = server.stream();
            stream.subscriber = subscriber;
            subscriber.onSubscribe(stream);
            return CompletableFuture.completedFuture(new Response<>(answer.status(), null, request));
        }
        subscriber.onSubscribe(new Flow.Subscription() {
            private boolean done;

            @Override
            public void request(long n) {
                if (!done) {
                    done = true;
                    if (!answer.body().isEmpty()) {
                        subscriber.onNext(List.of(ByteBuffer.wrap(answer.body().getBytes(StandardCharsets.UTF_8))));
                    }
                    subscriber.onComplete();
                }
            }

            @Override
            public void cancel() {
                done = true;
            }
        });
        return subscriber.getBody().toCompletableFuture()
            .thenApply(body -> (HttpResponse<T>) new Response<>(answer.status(), body, request));
    }

    @Override
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest request,
            HttpResponse.BodyHandler<T> handler, HttpResponse.PushPromiseHandler<T> push) {
        return sendAsync(request, handler);
    }

    @Override
    public <T> HttpResponse<T> send(HttpRequest request, HttpResponse.BodyHandler<T> handler) {
        return sendAsync(request, handler).join();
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
        } catch (NoSuchAlgorithmException e) {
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
