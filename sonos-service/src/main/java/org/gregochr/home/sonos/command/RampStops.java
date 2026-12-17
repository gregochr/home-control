package org.gregochr.home.sonos.command;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandId;

/**
 * Remembers, for the ramps whose device is being paused at their end, that the room was seen stopped since the pause
 * went out. A pause that is tried again must not run once that is so: the first try landed, or the user has stopped or
 * resumed the room since, and either way a second pause is not the ramp's to make. The watch notes it from the reports
 * ({@code RampWatch.onPausing}); the end's executor asks. Bounded: the oldest ramp is forgotten first, and a forgotten
 * one is only paused again, as it would be without this memory.
 */
public final class RampStops {

    private static final int REMEMBERED = 256;

    private final Set<CommandId> stopped = Collections.newSetFromMap(new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<CommandId, Boolean> eldest) {
            return size() > REMEMBERED;
        }
    });

    /**
     * Notes that the room of a ramp that is being paused was seen stopped.
     *
     * @param ramp the ramp's command
     */
    public void note(CommandId ramp) {
        synchronized (stopped) {
            stopped.add(ramp);
        }
    }

    /**
     * Tells whether the room of the ramp was seen stopped while the pause was going out.
     *
     * @param ramp the ramp's command
     * @return true if it was
     */
    public boolean seen(CommandId ramp) {
        synchronized (stopped) {
            return stopped.contains(ramp);
        }
    }
}
