package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;

/**
 * The rooms a reload is stopping and starting just now, so that the ramp watch does not take the reload's own
 * {@code STOPPED} for someone stopping the room (docs/STEP-11.md 3.1). A window closes when the room is seen playing
 * after the reload's calls were made, or after {@link #LONGEST}.
 */
public final class ReloadWindows {

    /** The longest a window stays open. */
    static final Duration LONGEST = Duration.ofSeconds(10);

    private record Window(Deadline until, boolean sent) {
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

    /** A reload is about to send to these rooms, named by their hashed ids. */
    void begin(Collection<String> rooms) {
        rooms.forEach(room -> windows.put(room, new Window(Deadline.after(ticker, LONGEST), false)));
    }

    /** The reload's calls have been made. */
    void sent(Collection<String> rooms) {
        rooms.forEach(room -> windows.computeIfPresent(room, (key, open) -> new Window(open.until(), true)));
    }

    /** Whether a room's stop is the reload's own. */
    boolean stopping(String room) {
        Window window = windows.get(room);
        return window != null && !window.until().hasPassed();
    }

    /** The room is playing: a window whose calls have been made is over. */
    void playing(String room) {
        windows.computeIfPresent(room, (key, open) -> open.sent() ? null : open);
    }
}
