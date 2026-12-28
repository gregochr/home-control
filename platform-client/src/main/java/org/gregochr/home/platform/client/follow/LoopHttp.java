package org.gregochr.home.platform.client.follow;

import java.net.http.HttpClient;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** One loop's HTTP/1.1 client and the virtual-thread executor it runs on, whose threads are numbered. */
final class LoopHttp {

    private final ExecutorService executor;
    private final HttpClient client;

    LoopHttp(String threadPrefix, StreamSettings settings) {
        this.executor = Executors.newThreadPerTaskExecutor(
            Thread.ofVirtual().name(threadPrefix, 0).factory());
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
