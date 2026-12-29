package org.gregochr.home.sonos.evening;

import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.What;

/** Evenings of an heir, of what a group is asked, and of a load that lands (version 3, sections 1 and 4). */
final class HeirEvenings {

    private HeirEvenings() {
    }

    static void tell() {
        stoppedTwiceOverACallOut();
        joined("T1", "a pair loses its leader, the heir's first word as a leader is STOPPED").at(10, What.AWAY)
            .at(30, What.LEAVE_GROUP, "EMPTY STOPPED REST_STOPPED").hears(90, 1, Sound.SILENT, Sound.RADIO);
        joined("T2", "as T1, the heir seen playing and sounding as a leader, then stopped in the app")
            .at(10, What.AWAY).at(30, What.LEAVE_GROUP, "EMPTY STOPPED").of(31, 2, What.MUSIC_HEARD, "")
            .of(200, 2, What.APP_STOP, "").hears(300, 0, Sound.SILENT, Sound.SILENT);
        joined("T3", "paused on the deck as a group, the leader leaves, then the heir's listener is lost")
            .at(10, What.DECK_PAUSE, "REACHES_STOPPED").at(20, What.LEAVE_GROUP, "EMPTY STOPPED")
            .of(30, 2, What.SPEAKER_CONNECTS, "").of(40, 2, What.LISTENER_LOST, "WRITE_STUCK")
            .hears(300, 0, Sound.SILENT, Sound.SILENT);
        joined("TR12", "a debt open, the leader leaves, and the heir is told only 5 s later that it leads")
            .at(10, What.AWAY)
            .at(30, What.LEAVE_GROUP, "EMPTY STOPPED HEIR_LATE").hears(90, 1, Sound.SILENT, Sound.RADIO);
        landing("T4", "a restore times out over a room stopped on that address, and lands later")
            .hears(300, ANY_RESTORES, Sound.RADIO);
        evening("T4b", "a favourite's call times out over a room already stopped on that address, lands later")
            .room(Address.RADIO_RELAY, State.STOPPED).at(5, What.STATION_SLOW, "999")
            .at(6, What.APP_STOP)
            .at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").at(45, What.SEND_LANDS).at(60, What.STATION_OPENS)
            .hears(300, ANY_RESTORES, Sound.RADIO);
    }

    /** Section 11: a stop where a call is unanswered reads as its landing, once; the next one is a person's. */
    private static void stoppedTwiceOverACallOut() {
        evening("LS1", "a call times out over a sounding room, a person stops it, and again once it is back")
            .sounding().at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").unreported(12, What.APP_STOP, "")
            .at(120, What.APP_STOP).hears(300, 1, Sound.SILENT);
    }

    private static final int ANY_RESTORES = Evening.ANY;

    private static Night evening(String id, String title) {
        return new Night(id, title);
    }

    /** Room 1 sounding on the relay, room 2 joined to it. */
    private static Night joined(String id, String title) {
        return evening(id, title).room(1, Address.RADIO_RELAY, State.PLAYING, 1)
            .room(2, Address.ALBUM, State.STOPPED, 2).of(5, 2, What.JOIN, "1");
    }

    private static Night landing(String id, String title) {
        return evening(id, title).room(Address.RADIO_DIRECT, State.PLAYING).at(100, What.AWAY)
            .at(130, What.BACK, "STOPPED").at(135, What.NEXT_SEND_TIMES_OUT).at(148, What.SEND_LANDS);
    }
}
