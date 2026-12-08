package org.gregochr.home.deck.events;

import java.net.http.HttpClient;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One loop's HTTP/1.1 client and the virtual-thread executor it runs on, named {@code deck-http-<service>-N}. */
final class LoopHttp {

    private final ExecutorService executor;
    private final HttpClient client;

    LoopHttp(ServiceName service, StreamSettings settings) {
        this.executor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name("deck-http-" + service.wire() + "-", 0).factory());
        this.client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(settings.connectTimeout()).executor(executor).build();
    }

    HttpClient client() {
        return client;
    }

    /** Closes every connection the client holds and stops the executor. */
    void shutdown() {
        client.shutdownNow();
        executor.shutdownNow();
    }
}
