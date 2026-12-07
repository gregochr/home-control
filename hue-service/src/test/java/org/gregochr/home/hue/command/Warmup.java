package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.bridge.FakeBridge;

/** Opens several TLS connections to the fake bridge before a test's timed part, so none is cold inside it. */
final class Warmup {

    private static final String PATH = "/clip/v2/resource";

    private Warmup() {
    }

    /**
     * Opens {@code count} connections at once and keeps them in the client's pool, so that a test holding several
     * requests concurrently never pays for a cold TLS handshake inside its real-time connect timeout. Every request
     * is held until all have arrived, which forces separate connections; the requests are then forgotten.
     */
    static void connections(BridgeKit kit, BridgeClient client, int count) throws Exception {
        CountDownLatch all = new CountDownLatch(1);
        for (int i = 0; i < count; i++) {
            kit.fake().enqueueAt(PATH, FakeBridge.holdUntil(all, FakeBridge.json(200, HueRig.OK)));
        }
        List<Thread> callers = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            callers.add(Thread.ofVirtual().start(() -> call(kit, client)));
        }
        kit.fake().awaitRequestsTo(PATH, count);
        all.countDown();
        for (Thread caller : callers) {
            caller.join();
        }
        kit.fake().forgetRequests();
    }

    private static void call(BridgeKit kit, BridgeClient client) {
        try {
            client.getAll(kit.clock().instant().plus(Duration.ofHours(1)));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
