package org.gregochr.home.hue.bridge;

import java.util.List;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * The safety net for anything the bridge silently drops from the event stream (PLAN 6.3): it reads
 * {@code grouped_light} and {@code scene} through the limiter and merges each read into the cache. A difference is
 * logged at INFO with the resource type and the count, never a name or an id, and the listener is told once if the
 * cache changed, and the event stream is forced to reconnect, because a difference means it missed something (the
 * new connection resyncs with a full read). {@link #runTopology()} is the wider read a command starts when the
 * bridge says a resource it thought it had is gone: it also reads {@code room}, {@code zone}, {@code device} and
 * {@code light}, and because a merge replaces a type's resources with what the bridge listed, a room or zone whose
 * delete event was lost is removed from the cache. Results feed the {@link BridgeHealth} rules like any call's. It
 * does nothing before the first full read, and a read that an event batch overtook is dropped and made again next
 * time. A run that begins while the last is still going is skipped.
 */
final class Reconciler implements Runnable {

    private static final Logger LOG = LoggerFactory.getLogger(Reconciler.class);
    private static final List<String> TYPES = List.of(ResourceTypes.GROUPED_LIGHT, ResourceTypes.SCENE);
    private static final List<String> TOPOLOGY = List.of(ResourceTypes.ROOM, ResourceTypes.ZONE,
        ResourceTypes.DEVICE, ResourceTypes.LIGHT, ResourceTypes.GROUPED_LIGHT, ResourceTypes.SCENE);

    private final BridgeClient client;
    private final BridgeCache cache;
    private final BridgeHealth health;
    private final AtomicBoolean running = new AtomicBoolean();

    Reconciler(BridgeClient client, BridgeCache cache, BridgeHealth health) {
        this.client = client;
        this.cache = cache;
        this.health = health;
    }

    @Override
    public void run() {
        run(TYPES);
    }

    /** Reads rooms, zones, devices, lights, grouped lights and scenes, one limiter slot each; see the class note. */
    void runTopology() {
        run(TOPOLOGY);
    }

    private void run(List<String> types) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            reconcile(types);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.debug("Reconciliation was interrupted");
        } finally {
            running.set(false);
        }
    }

    private void reconcile(List<String> types) throws InterruptedException {
        if (cache.current().bridge().isEmpty()) {
            return;
        }
        boolean changed = false;
        for (String type : types) {
            long version = cache.version();
            BridgeResult<JsonNode> read = client.getType(type, client.backgroundDeadline());
            health.record(read);
            if (read instanceof Ok<JsonNode> ok) {
                changed |= merge(type, ok.body(), version);
            }
        }
        if (changed) {
            health.cacheChanged(cache::current);
            health.forceReconnect();
        }
    }

    private boolean merge(String type, JsonNode body, long version) {
        OptionalInt differences = cache.reconcile(type, body, version);
        if (differences.isEmpty()) {
            LOG.debug("Reconciliation of {} was dropped: the read was stale or malformed", type);
            return false;
        }
        if (differences.getAsInt() > 0) {
            LOG.info("Reconciliation found {} difference(s) in {} resources", differences.getAsInt(), type);
        }
        return differences.getAsInt() > 0;
    }
}
