package org.gregochr.home.hue.bridge;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The liveness probe: {@code GET /clip/v2/resource/bridge} through the limiter, as a group call. The bridge sends
 * no keep-alive on the event stream (spike B5), so the probe is what notices a dead stream: its result goes to the
 * {@link BridgeHealth} rules like any call's, and two timeouts in a row take the bridge offline and force a
 * reconnect. A run that begins while the last is still going is skipped.
 */
final class BridgeProbe implements Runnable {

    private static final Logger LOG = LoggerFactory.getLogger(BridgeProbe.class);

    private final BridgeClient client;
    private final BridgeHealth health;
    private final AtomicBoolean running = new AtomicBoolean();

    BridgeProbe(BridgeClient client, BridgeHealth health) {
        this.client = client;
        this.health = health;
    }

    @Override
    public void run() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            long since = health.generation();
            health.record(client.getType(ResourceTypes.BRIDGE, client.backgroundDeadline()), since);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.debug("The liveness probe was interrupted");
        } finally {
            running.set(false);
        }
    }
}
