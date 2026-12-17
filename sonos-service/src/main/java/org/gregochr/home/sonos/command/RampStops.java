package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.Queue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.command.CommandId;

/**
 * Remembers, for the ramps whose device is being paused at their end, that the room was seen stopped since the pause
 * went out. A pause that is tried again must not run once that is so: the first try landed, or the user has stopped or
 * resumed the room since, and either way a second pause is not the ramp's to make. The watch notes it from the reports
 * ({@code RampWatch.onPausing}); the end's executor asks. Bounded: the oldest ramp is forgotten first, and a forgotten
 * one is only paused again, as it would be without this memory.
 *
 * <p>Lock-free: {@link #seen} is a read of a concurrent map and takes no lock and no monitor, because the end asks it
 * as one of the final checks before a pause is sent, where nothing may wait (see {@code CoordinatorHold}).
 */
public final class RampStops {

    private static final int REMEMBERED = 256;

    private final ConcurrentHashMap<CommandId, Boolean> stopped = new ConcurrentHashMap<>();
    private final Queue<CommandId> oldestFirst = new ConcurrentLinkedQueue<>();
    private final AtomicInteger size = new AtomicInteger();

    /**
     * Notes that the room of a ramp that is being paused was seen stopped.
     *
     * @param ramp the ramp's command
     */
    public void note(CommandId ramp) {
        if (stopped.putIfAbsent(ramp, Boolean.TRUE) == null) {
            oldestFirst.add(ramp);
            if (size.incrementAndGet() > REMEMBERED) {
                Optional.ofNullable(oldestFirst.poll()).ifPresent(eldest -> {
                    stopped.remove(eldest);
                    size.decrementAndGet();
                });
            }
        }
    }

    /**
     * Tells whether the room of the ramp was seen stopped while the pause was going out. Takes no lock.
     *
     * @param ramp the ramp's command
     * @return true if it was
     */
    public boolean seen(CommandId ramp) {
        return stopped.containsKey(ramp);
    }
}
