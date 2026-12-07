package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Waits, in real time, for the unsubscribes and in-flight calls of a shutdown, up to the shutdown budget. */
final class ShutdownWait {

    private static final Logger LOG = LoggerFactory.getLogger(ShutdownWait.class);

    private ShutdownWait() {
    }

    static void await(List<CompletableFuture<Void>> all, long millis) {
        try {
            CompletableFuture.allOf(all.toArray(CompletableFuture[]::new)).get(millis, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            LOG.warn("Unsubscribing did not finish within the shutdown budget; the rest are left to expire");
        } catch (ExecutionException e) {
            LOG.warn("Unsubscribing failed: {}", e.getCause().getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
