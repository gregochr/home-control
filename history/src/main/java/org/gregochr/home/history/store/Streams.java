package org.gregochr.home.history.store;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * What the store keeps in memory of each service's stream: when it was last heard, and what of it was lost. The store's
 * lock guards it.
 */
final class Streams {

    private static final Duration HEARD_EVERY = Duration.ofMinutes(1);
    /** No event that comes next can be trusted to follow on. */
    private static final long ANY = -1;

    private final LongSupplier ticker;
    private final Map<String, String> heard = new HashMap<>();
    /** The ticker when each of {@link #heard} last moved, to measure the service's clock against. */
    private final Map<String, Long> heardTick = new HashMap<>();
    private final Map<String, Deadline> saveHeard = new HashMap<>();
    /** The services heard from since the store was made: what closing saves. */
    private final Set<String> followed = new HashSet<>();
    /**
     * The services something of which was lost since their last committed event or snapshot: when each was last
     * heard stands still until then. The number is that of the one refused event that may come again, or
     * {@link #ANY}.
     */
    private final Map<String, Long> lost = new HashMap<>();

    Streams(LongSupplier ticker) {
        this.ticker = ticker;
    }

    /** When the stream was last heard, by the service's time, or null if not since the store was made. */
    String heard(String service) {
        return heard.get(service);
    }

    /** When the stream was last heard moves: by the service's time, with the ticker of the call noted beside it. */
    void hear(String service, String time, long tick) {
        heard.put(service, time);
        heardTick.put(service, tick);
    }

    /** The milliseconds of the ticker since the stream was last heard, or null if the store did not see it move. */
    Long ran(String service, long tick) {
        Long then = heardTick.get(service);
        return then == null ? null : Duration.ofNanos(tick - then).toMillis();
    }

    void follow(String service) {
        followed.add(service);
    }

    List<String> followed() {
        return List.copyOf(followed);
    }

    /** Whether a heartbeat has to be saved now rather than left for a later one. */
    boolean saveDue(String service) {
        Deadline due = saveHeard.get(service);
        return due == null || due.hasPassed();
    }

    /** It has just been saved, so it need not be for a while. */
    void saved(String service) {
        saveHeard.put(service, Deadline.after(ticker, HEARD_EVERY));
    }

    /** The next heartbeat has to be saved. */
    void saveNext(String service) {
        saveHeard.remove(service);
    }

    boolean isLost(String service) {
        return lost.containsKey(service);
    }

    /** Whether this event follows on: nothing was lost, or it is the one refused event come again. */
    boolean follows(String service, long seq) {
        Long refused = lost.get(service);
        return refused == null || refused == seq;
    }

    /** A refused event or snapshot: only that same event, sent again, still follows on. */
    void lose(String service, long seq) {
        lost.merge(service, seq, (before, now) -> before.equals(now) ? before : ANY);
    }

    /** Something was lost that cannot come again. */
    void loseAll(String service) {
        lost.put(service, ANY);
    }

    void found(String service) {
        lost.remove(service);
    }
}
