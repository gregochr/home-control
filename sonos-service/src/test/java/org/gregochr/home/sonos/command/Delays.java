package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.command.HouseholdWorld.Draw;

/** The two delays of a story's household, never one (version 3, section 14). */
final class Delays {

    private final HouseholdWorld world;

    Delays(HouseholdWorld world) {
        this.world = world;
    }

    /** Outside: how long what comes from outside is on its way before the service stamps it. */
    int outside(RoomEvent event) {
        if (world.forced != null) {
            return world.forced;
        }
        boolean fromOutside = event instanceof RoomEvent.Seen || event instanceof RoomEvent.SoundBegins
            || event instanceof RoomEvent.Judged || event instanceof RoomEvent.Offline;
        int by = fromOutside && world.chance(Draw.TELLING, 6) ? 1 + world.next(Draw.TELLING, 25) : 0;
        // The service's own read is known to it before it decides (section 12): drawn for, and not held.
        return ownRead(event) ? 0 : by;
    }

    /** Inside, from the stamp to the memory: 95 in 100 at once, 1 in 500 up to 5 s, the rest a second. */
    int inside(RoomEvent event) {
        if (ownRead(event)) {
            return 0;
        }
        int draw = world.next(Draw.INSIDE, 500);
        if (draw == 0) {
            return 1 + world.next(Draw.INSIDE, 5);
        }
        return draw < 25 ? 1 : 0;
    }

    private static boolean ownRead(RoomEvent event) {
        return event instanceof RoomEvent.Seen seen && seen.from() == RoomEvent.From.READ;
    }
}
