package org.gregochr.home.sonos.command;

import java.util.Map;
import java.util.function.BiConsumer;

/**
 * What is told when a room leaves its group: of the leaver, of the room that leads the rest, and of the debt.
 *
 * @param leaver the room that leaves
 * @param next the room that leads the rest
 * @param stays whether the debt stays with the leaver
 * @param tell how a room is told
 */
record EveningSplit(EveningRoom leaver, EveningRoom next, boolean stays, BiConsumer<EveningRoom, RoomEvent> tell) {

    /**
     * Tells it as the step says: at once; LATE, all of it a second later; or HEIR_LATE, the room that leads the rest
     * being told that it leads only 5 s after the rest, a hand-over to it too.
     */
    void told(String how, long second, Map<Long, Runnable> later) {
        boolean heirLate = how.equals("HEIR_LATE");
        Runnable now = () -> {
            tell.accept(leaver, new RoomEvent.Regrouped(stays));
            if (!heirLate) {
                leads();
            }
            // A debt let go of a moment ago, for what was chosen, is handed on with the group change.
            if (leaver.facts().kept() != null) {
                tell.accept(next, new RoomEvent.Inherit(leaver.name()));
            }
        };
        if (how.equals("LATE")) {
            later.put(second + 1, now);
        } else {
            now.run();
        }
        if (heirLate) {
            later.put(second + 5, this::leads);
        }
    }

    private void leads() {
        tell.accept(next, new RoomEvent.Regrouped(true));
    }
}
