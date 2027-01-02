package org.gregochr.home.sonos.upnp.link;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Full reads, coalesced per key (PLAN 5.7): each key is idle, running, or running with one pending. A request while
 * running makes it pending, and any further request changes nothing; when the read ends a pending one starts. So a
 * burst of any size causes at most two reads. Reads run on the executor's (virtual) threads.
 *
 * @param <K> the key
 */
final class CoalescedReads<K> {

    private static final Logger LOG = LoggerFactory.getLogger(CoalescedReads.class);

    private enum State { RUNNING, PENDING }

    private final Executor executor;
    private final Consumer<K> read;
    private final Map<K, State> states = new HashMap<>();

    CoalescedReads(Executor executor, Consumer<K> read) {
        this.executor = executor;
        this.read = read;
    }

    void request(K key) {
        synchronized (this) {
            State state = states.get(key);
            if (state != null) {
                states.put(key, State.PENDING);
                return;
            }
            states.put(key, State.RUNNING);
        }
        executor.execute(() -> run(key));
    }

    /** Whether a read of this key is running or wanted. */
    synchronized boolean busy(K key) {
        return states.containsKey(key);
    }

    private void run(K key) {
        do {
            try {
                read.accept(key);
            } catch (RuntimeException e) {
                LOG.warn("A full read failed: {}", e.getClass().getSimpleName());
            }
        } while (again(key));
    }

    private synchronized boolean again(K key) {
        if (states.get(key) == State.PENDING) {
            states.put(key, State.RUNNING);
            return true;
        }
        states.remove(key);
        return false;
    }
}
