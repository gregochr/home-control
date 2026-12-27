package org.gregochr.home.music.apple;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;

import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;

/** The JDK's client through platform-core's {@link DeadlineExchange}: no redirects, no proxy, at most 1 MB. */
final class HttpAppleTransport implements AppleTransport {

    static final long MAX_BODY_BYTES = 1_048_576;

    private final HttpClient client;
    private final DeadlineExchange exchange;

    HttpAppleTransport() {
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).proxy(HttpClient.Builder.NO_PROXY).build();
        this.exchange = new DeadlineExchange(client, MAX_BODY_BYTES);
    }

    HttpClient client() {
        return client;
    }

    @Override
    public Exchange get(URI uri, Duration limit) throws InterruptedException {
        return exchange.send(HttpRequest.newBuilder(uri).header("User-Agent", "home-control-music").GET(), limit);
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
