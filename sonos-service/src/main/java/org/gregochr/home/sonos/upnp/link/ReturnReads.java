package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * Spaces out, for each player, the full reads its becoming usable asks for (ADR-0043). A speaker that fails one request
 * and answers the rest goes offline on that request and online on the next answer, and each time it came back it was
 * read again, which made the failing request again: without end.
 *
 * <p>The first read runs at once. Any more asked for within {@code SPACING} of the last one become one, made when that
 * time is over, if the player is still there. Measured on the monotonic ticker.
 */
final class ReturnReads {

    static final Duration SPACING = Duration.ofSeconds(10);

    private static final class Window {

        private final Deadline end;
        private boolean waiting;

        private Window(Deadline end) {
            this.end = end;
        }
    }

    private final LongSupplier ticker;
    private final Scheduler scheduler;
    private final Executor executor;
    private final Predicate<PlayerId> usable;
    private final Consumer<PlayerId> read;
    private final Map<PlayerId, Window> windows = new HashMap<>();
    private boolean stopped;

    ReturnReads(LongSupplier ticker, Scheduler scheduler, Executor executor, Predicate<PlayerId> usable,
            Consumer<PlayerId> read) {
        this.ticker = ticker;
        this.scheduler = scheduler;
        this.executor = executor;
        this.usable = usable;
        this.read = read;
    }

    /** A player has become usable: it is read now, else once when the time since its last read is over. */
    void returned(PlayerId player) {
        Duration wait = null;
        Window window;
        synchronized (this) {
            if (stopped) {
                return;
            }
            window = windows.get(player);
            if (window == null || !window.waiting && !window.end.remaining().isPositive()) {
                windows.put(player, new Window(Deadline.after(ticker, SPACING)));
            } else if (window.waiting) {
                return;
            } else {
                window.waiting = true;
                wait = window.end.remaining();
            }
        }
        if (wait == null) {
            read.accept(player);
        } else {
            Window waited = window;
            scheduler.schedule(() -> executor.execute(() -> trail(player, waited)), wait);
        }
    }

    /** Forgets the players that are not in the set: a read waiting for one is dropped, and it starts afresh. */
    synchronized void retain(Set<PlayerId> players) {
        windows.keySet().retainAll(players);
    }

    /** Nothing is read after this. */
    synchronized void stop() {
        stopped = true;
    }

    private void trail(PlayerId player, Window waited) {
        synchronized (this) {
            // a player forgotten meanwhile, and perhaps back since, is not the one that was waited for
            if (!windows.remove(player, waited)) {
                return;
            }
        }
        if (usable.test(player)) {
            // with no window now, this reads at once and opens the next
            returned(player);
        }
    }
}
