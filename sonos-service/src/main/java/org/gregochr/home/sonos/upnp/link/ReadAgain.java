package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * When a full read of a source that is still lost is asked for again: nothing else may ask until the sweep. One
 * waits for each source at most, and a shorter wait takes the place of a longer one. A read that was overtaken is
 * asked again after the shortest wait, so that a speaker sending events all the time is not read all the time; one
 * that failed waits twice as long each time, up to the longest. The grouping and the favourites are each one source,
 * whichever player was asked. A player that has left the topology is forgotten with its own sources.
 */
final class ReadAgain {

    /** The one ask that waits for a source: told from any it replaced by being this very object. */
    private static final class Ask {
        private final Duration wait;

        private Ask(Duration wait) {
            this.wait = wait;
        }
    }

    private final Consumer<LinkKey> request;
    private final BiConsumer<Runnable, Duration> later;
    private final Predicate<LinkKey> known;
    private final Duration shortest;
    private final Duration longest;
    private final Map<Object, Ask> waiting = new HashMap<>();
    private final Map<Object, Duration> waits = new HashMap<>();

    ReadAgain(Consumer<LinkKey> request, BiConsumer<Runnable, Duration> later, Predicate<LinkKey> known,
              Duration shortest, Duration longest) {
        this.request = request;
        this.later = later;
        this.known = known;
        this.shortest = shortest;
        this.longest = longest;
    }

    /**
     * A read is wanted shortly, though none has failed: an event was applied while one was under way, or a loss was
     * counted that nothing else may make up for.
     */
    void soon(LinkKey key) {
        ask(key, shortest);
    }

    /** The speaker did not answer the read. */
    void failed(LinkKey key) {
        Duration wait;
        synchronized (this) {
            if (!known.test(key)) {
                waits.remove(Sources.source(key));
                return;
            }
            // a retry that is waiting stands for this failure too, unless an answered read has started the waits over
            if (waiting.containsKey(Sources.source(key)) && waits.containsKey(Sources.source(key))) {
                return;
            }
            Duration last = waits.get(Sources.source(key));
            wait = last == null ? shortest : last.multipliedBy(2);
            wait = wait.compareTo(longest) > 0 ? longest : wait;
            waits.put(Sources.source(key), wait);
        }
        ask(key, wait);
    }

    /** No call could be made, for want of an address: it is asked again after the same wait, which no failure grew. */
    void notMade(LinkKey key) {
        Duration wait;
        synchronized (this) {
            wait = waits.getOrDefault(Sources.source(key), shortest);
        }
        ask(key, wait);
    }

    /** Whether a read of the source is already waiting to be made. */
    synchronized boolean waiting(LinkKey key) {
        return waiting.containsKey(Sources.source(key));
    }

    /** A read of the source was answered, so the next failure starts from the shortest wait again. */
    synchronized void answered(LinkKey key) {
        waits.remove(Sources.source(key));
    }

    private void ask(LinkKey key, Duration wait) {
        Ask ask = new Ask(wait);
        synchronized (this) {
            Ask pending = waiting.get(Sources.source(key));
            if (pending != null && pending.wait.compareTo(wait) <= 0) {
                return;
            }
            waiting.put(Sources.source(key), ask);
        }
        later.accept(() -> {
            synchronized (this) {
                if (!waiting.remove(Sources.source(key), ask) || !known.test(key)) {
                    return;
                }
            }
            request.accept(key);
        }, wait);
    }
}
