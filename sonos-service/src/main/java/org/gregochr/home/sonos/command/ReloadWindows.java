package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The rooms a reload is stopping and starting just now, so that the ramp watch does not take the reload's own
 * {@code STOPPED} for someone stopping the room (docs/STEP-11.md 3.1). A window has no limit while the reload's calls
 * are in flight: several may each take their full time. Once they were made, it closes when the room is seen playing
 * having first been seen stopped since they began (a late report of what played before closes nothing), or
 * {@link #LONGEST} after them.
 */
public final class ReloadWindows {

    /** The longest a window stays open once the reload's calls have been made. */
    static final Duration LONGEST = Duration.ofSeconds(10);

    /** A window: {@code until} is null, and it does not expire, until the reload's calls have been made. */
    private record Window(Deadline until, boolean stopped) {

        boolean sent() {
            return until != null;
        }

        boolean open() {
            return until == null || !until.hasPassed();
        }
    }

    private final LongSupplier ticker;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    /**
     * Creates the windows.
     *
     * @param ticker the monotonic source
     */
    public ReloadWindows(LongSupplier ticker) {
        this.ticker = ticker;
    }

    /**
     * A reload is about to send to these rooms, named by their hashed ids. Every caller must call {@link #sent} for
     * them in a {@code finally}: nothing else ends a window.
     */
    void begin(Collection<String> rooms) {
        rooms.forEach(room -> windows.put(room, new Window(null, false)));
    }

    /** The reload's calls have been made, or given up: the limit counts from now. */
    void sent(Collection<String> rooms) {
        rooms.forEach(room -> windows.computeIfPresent(room,
            (key, open) -> new Window(Deadline.after(ticker, LONGEST), open.stopped())));
    }

    /** Whether a room's stop is the reload's own. */
    boolean stopping(String room) {
        Window window = windows.computeIfPresent(room,
            (key, open) -> new Window(open.until(), true));
        return window != null && window.open();
    }

    /** The room is playing: a window that has made its calls and had its stop is over. */
    void playing(String room) {
        windows.computeIfPresent(room, (key, open) -> open.sent() && open.stopped() ? null : open);
    }
}
