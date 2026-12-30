package org.gregochr.home.hue.bridge;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.JsonNode;

/**
 * The safety net for anything the bridge silently drops from the event stream (PLAN 6.3): it reads
 * {@code grouped_light} and {@code scene} through the limiter and merges each read into the cache. A difference is
 * logged at INFO with the resource type and the count, never a name or an id, and the listener is told once if the
 * cache changed. The event stream is forced to reconnect (the new connection resyncs with a full read) only when a
 * difference persists: a type that differed on the last periodic run differs again on this one. A single difference
 * is usually an event still in flight when the read was made, and a busy house would otherwise tear the stream down
 * every period. A read that forces a reconnect says the stream is lost before it is merged, so that no corrected
 * value is told as heard, and the reconnect then follows however the run ends (ADR-0045). {@link #runTopology()} is
 * the wider read a command starts when the bridge says a resource it thought it had is gone: it also reads
 * {@code room}, {@code zone}, {@code device} and {@code light}, and because a merge replaces a type's resources with
 * what the bridge listed, a room or zone whose delete event was lost is removed from the cache. Results feed the
 * {@link BridgeHealth} rules like any call's. It does nothing before the first full read, and a read that an event
 * batch overtook is dropped and made again next time. A run that begins while the last is still going is skipped.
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
    private final Set<String> differed = ConcurrentHashMap.newKeySet();

    Reconciler(BridgeClient client, BridgeCache cache, BridgeHealth health) {
        this.client = client;
        this.cache = cache;
        this.health = health;
    }

    @Override
    public void run() {
        run(TYPES, true);
    }

    /**
     * Reads rooms, zones, devices, lights, grouped lights and scenes, one limiter slot each; see the class note. A
     * difference here forces a reconnect at once: a command's 404 or a missing light already says the cache is wrong.
     */
    void runTopology() {
        run(TOPOLOGY, false);
    }

    private void run(List<String> types, boolean periodic) {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            reconcile(types, periodic);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            LOG.debug("Reconciliation was interrupted");
        } finally {
            running.set(false);
        }
    }

    private void reconcile(List<String> types, boolean periodic) throws InterruptedException {
        if (cache.current().bridge().isEmpty()) {
            return;
        }
        boolean changed = false;
        boolean force = false;
        try {
            for (String type : types) {
                long version = cache.version();
                long since = health.mark();
                BridgeResult<JsonNode> read = client.getType(type, client.backgroundDeadline());
                health.record(read, since);
                if (read instanceof Ok<JsonNode> ok) {
                    if (forces(type, cache.differing(type, ok.body(), version), periodic)) {
                        // said before each such merge: an event could else tell a corrected value as certain, and
                        // the stream may have caught up again since it was last said
                        force = true;
                        health.streamLost();
                    }
                    OptionalInt merged = merge(type, ok.body(), version);
                    if (merged.isPresent()) {
                        boolean differs = merged.getAsInt() > 0;
                        changed |= differs;
                        remember(type, differs, periodic);
                    }
                }
            }
            if (changed) {
                health.cacheChanged(cache::current);
            }
        } finally {
            // once the loss is said only a new connection restores what is heard, however this run ends
            if (force) {
                reconnect(periodic);
            }
        }
    }

    private void reconnect(boolean periodic) {
        LOG.info("Reconciliation is reconnecting the event stream: {}", periodic
            ? "a difference persisted across two runs" : "the topology read found a difference");
        differed.clear();
        health.forceReconnect();
    }

    /** Whether what was found of a type is to be answered with a new connection; see the class note. */
    private boolean forces(String type, OptionalInt differences, boolean periodic) {
        return differences.orElse(0) > 0 && (!periodic || differed.contains(type));
    }

    /** Notes whether the type differed on this periodic run, for the next one. */
    private void remember(String type, boolean differs, boolean periodic) {
        if (!periodic) {
            return;
        }
        if (differs) {
            differed.add(type);
        } else {
            differed.remove(type);
        }
    }

    private OptionalInt merge(String type, JsonNode body, long version) {
        OptionalInt differences = cache.reconcile(type, body, version);
        if (differences.isEmpty()) {
            LOG.debug("Reconciliation of {} was dropped: the read was stale or malformed", type);
        } else if (differences.getAsInt() > 0) {
            LOG.info("Reconciliation found {} difference(s) in {} resources", differences.getAsInt(), type);
        }
        return differences;
    }
}
