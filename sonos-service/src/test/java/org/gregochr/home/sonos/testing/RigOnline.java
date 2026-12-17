package org.gregochr.home.sonos.testing;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.command.ReportedOnlineAvailability;
import org.gregochr.home.platform.core.testing.Eventually;

/**
 * Waits for a rig's rooms to be reported online. The reports are made on other threads, and the ramp runner judges a
 * room by what the store holds and skips the point of a ramp whose room has not reported yet, so a test that moves the
 * manual clock before then finds no point (a loaded machine shows it).
 */
final class RigOnline {

    private RigOnline() {
    }

    /**
     * Returns once the store holds every numbered room as reported online.
     *
     * @param rig the rig
     * @param players the numbers of the rooms
     */
    static void await(SonosRig rig, int... players) {
        AvailabilityCheck availability = new ReportedOnlineAvailability();
        for (int player : players) {
            ResourceId room = rig.room(player);
            Eventually.await("room " + player + " to be reported online",
                () -> !availability.offline(room, rig.store.get(room)));
        }
    }
}
