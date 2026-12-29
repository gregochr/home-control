package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.command.Diary.Kind;
import org.gregochr.home.sonos.evening.Evening.Address;

/** A music or silence press in a story's {@link Diary}; {@code since} is when it ran, else when it was pressed. */
final class DiaryPress {
    final long at;
    long since;
    boolean music;
    boolean ran;
    boolean heard;
    boolean stopped;
    boolean used;
    int stops;
    /** The address it loaded, or null for a play of what the room holds. */
    Address on;
    /** Why a silence that never reached the speaker is one the service no longer has, or null. */
    String forgotten;

    DiaryPress(long at, boolean music) {
        this.at = at;
        this.since = at;
        this.music = music;
    }

    /** Whether the last intent, of this press (or none) and what was done at the speaker, is silence. */
    static boolean silence(DiaryPress press, Act act) {
        if (act != null && (press == null || act.at > press.since)) {
            return act.kind != Kind.START && !act.undone;
        }
        return press != null && !press.music;
    }

    /** Whether this stop is the one that may be undone. */
    static boolean quickStop(DiaryPress press, Act act) {
        return act != null && act.kind == Kind.STOP && press != null && press.music && press.ran && !press.heard
            && !press.used && press.stops == 1 && act.at >= press.at && act.at - press.at <= 30;
    }
}
