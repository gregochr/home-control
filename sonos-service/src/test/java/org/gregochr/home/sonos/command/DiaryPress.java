package org.gregochr.home.sonos.command;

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
}
