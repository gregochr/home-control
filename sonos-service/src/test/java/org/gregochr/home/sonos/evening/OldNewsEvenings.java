package org.gregochr.home.sonos.evening;

import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.What;

/** Evenings of a report that may be old news: each arrives after the new load's answer though sent before it. */
final class OldNewsEvenings {

    private OldNewsEvenings() {
    }

    static void tell() {
        overTheFirst("V1", "a second favourite pressed over a sounding one; the first's PLAYING comes late")
            .at(11, What.LATE_REPORT, "RADIO_RELAY PLAYING").hears(300, 1, Sound.SECOND_STATION);
        new Night("V2", "moved to the relay, the old address's PLAYING comes late and the relay load fails")
            .room(Address.RADIO_DIRECT, State.PLAYING).at(9, What.CANT_REACH_RELAY).at(10, What.MOVE, "ANSWERED")
            .at(11, What.LATE_REPORT, "RADIO_DIRECT PLAYING").hears(300, 1, Sound.RADIO);
        stoppedThenTheOther("V3", "a second favourite pressed in a stopped room, the first's STOPPED comes late")
            .at(13, What.MUSIC_HEARD).hears(300, 0, Sound.SECOND_STATION);
        stoppedThenTheOther("V4", "as V3, stopped in the app 4 s after it opened")
            .at(13, What.MUSIC_HEARD).at(17, What.APP_STOP).hears(300, 0, Sound.SILENT);
        new Night("V5", "the same favourite pressed twice; the first's PLAYING comes late, the second never opens")
            .sounding().at(9, What.CANT_REACH_RELAY).at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(11, What.LATE_REPORT, "RADIO_RELAY PLAYING").hears(300, 1, Sound.RADIO);
        overTheFirst("V6", "as V1, the next read fails").at(11, What.NEXT_READ_FAILS)
            .at(11, What.LATE_REPORT, "RADIO_RELAY PLAYING").hears(300, 1, Sound.SECOND_STATION);
        new Night("V7", "as V3, the late STOPPED names no address")
            .room(Address.RADIO_RELAY, State.STOPPED).at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED")
            .at(11, What.LATE_REPORT, "RADIO_RELAY STOPPED UNNAMED")
            .at(13, What.MUSIC_HEARD).hears(300, 0, Sound.SECOND_STATION);
        new Night("V8", "a second favourite opening, something else picked in the app within 10 s")
            .sounding().at(9, What.STATION_SLOW, "1000").at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED")
            .at(12, What.SPEAKER_CONNECTS).at(18, What.APP_PLAY, "ALBUM").hears(300, 0, Sound.ALBUM);
        new Night("V9", "a second favourite never opens; the first is started again in the app 10 s later")
            .sounding().at(9, What.STATION_SLOW, "1000").at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED")
            .at(12, What.SPEAKER_CONNECTS).at(20, What.APP_PLAY, "RADIO_RELAY").hears(300, 0, Sound.RADIO);
    }

    /** A sounding room; a second favourite is pressed, and the speaker can't reach the relay for it. */
    private static Night overTheFirst(String id, String title) {
        return new Night(id, title).sounding().at(9, What.CANT_REACH_RELAY)
            .at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED");
    }

    private static Night stoppedThenTheOther(String id, String title) {
        return new Night(id, title).room(Address.RADIO_RELAY, State.STOPPED)
            .at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED").at(11, What.LATE_REPORT, "RADIO_RELAY STOPPED");
    }
}
