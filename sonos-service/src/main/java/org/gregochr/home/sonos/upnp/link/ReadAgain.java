package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * When a full read of a source that is still lost is asked for again: nothing else may ask until the sweep. One
 * waits for each source at most. A read that was overtaken is asked again after the shortest wait, so that a speaker
 * sending events all the time is not read all the time; one that failed waits twice as long each time, up to the
 * longest.
 */
final class ReadAgain {

    private final Consumer<LinkKey> request;
    private final BiConsumer<Runnable, Duration> later;
    private final Duration shortest;
    private final Duration longest;
    private final Set<LinkKey> waiting = new HashSet<>();
    private final Map<LinkKey, Duration> waits = new HashMap<>();

    ReadAgain(Consumer<LinkKey> request, BiConsumer<Runnable, Duration> later, Duration shortest,
              Duration longest) {
        this.request = request;
        this.later = later;
        this.shortest = shortest;
        this.longest = longest;
    }

    /** An event was applied while the read was under way. */
    void overtaken(LinkKey key) {
        ask(key, shortest);
    }

    /** The speaker did not answer the read. */
    void failed(LinkKey key) {
        Duration wait;
        synchronized (this) {
            if (waiting.contains(key)) {
                return;
            }
            Duration last = waits.get(key);
            wait = last == null ? shortest : last.multipliedBy(2);
            wait = wait.compareTo(longest) > 0 ? longest : wait;
            waits.put(key, wait);
        }
        ask(key, wait);
    }

    /** A read of the source was answered, so the next failure starts from the shortest wait again. */
    synchronized void answered(LinkKey key) {
        waits.remove(key);
    }

    private void ask(LinkKey key, Duration wait) {
        synchronized (this) {
            if (!waiting.add(key)) {
                return;
            }
        }
        later.accept(() -> {
            synchronized (this) {
                waiting.remove(key);
            }
            request.accept(key);
        }, wait);
    }
}
