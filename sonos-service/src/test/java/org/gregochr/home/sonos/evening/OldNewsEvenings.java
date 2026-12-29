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
        pressedOver("V1", "a second favourite pressed over a sounding one; the first's PLAYING comes late")
            .at(11, What.LATE_REPORT, "RADIO_RELAY PLAYING").hears(300, 1, Sound.SECOND_STATION);
        new Night("V2", "moved to the relay, the old address's PLAYING comes late and the relay load fails")
            .room(Address.RADIO_DIRECT, State.PLAYING)
                .at(9, What.CANT_REACH_RELAY).unreported(10, What.MOVE, "ANSWERED")
            .at(11, What.LATE_REPORT, "RADIO_DIRECT PLAYING").hears(300, 1, Sound.RADIO);
        stoppedThenTheOther("V3", "a second favourite pressed in a stopped room, the first's STOPPED comes late")
            .at(13, What.MUSIC_HEARD).hears(300, 0, Sound.SECOND_STATION);
        stoppedThenTheOther("V4", "as V3, stopped in the app 4 s after it opened")
            .at(13, What.MUSIC_HEARD).at(17, What.APP_STOP).hears(300, 0, Sound.SILENT);
        new Night("V5", "the same favourite pressed twice; the first's PLAYING comes late, the second never opens")
            .sounding().at(9, What.CANT_REACH_RELAY).at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(11, What.LATE_REPORT, "RADIO_RELAY PLAYING").hears(300, 1, Sound.RADIO);
        pressedOver("V6", "as V1, the next read fails").at(11, What.NEXT_READ_FAILS)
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
        theDoubtEnds();
        refused("CH7", "restore refused, the speaker gives up 6 s after play, no read gets through for 30 s")
            .at(16, What.NEXT_READ_FAILS).at(16, What.GIVES_UP).at(18, What.NEXT_READ_FAILS)
            .at(19, What.TAKES_LOADS).at(22, What.NEXT_READ_FAILS).at(30, What.NEXT_READ_FAILS)
            .hears(300, Evening.ANY, Sound.RADIO);
        refused("CH8", "as CH7, the speaker stopped 40 s after the press").at(50, What.GIVES_UP)
            .at(52, What.TAKES_LOADS).hears(300, Evening.ANY, Sound.SILENT);
    }

    /** A stopped room whose speaker takes no new address; play is pressed, and it can't open the relay's. */
    private static Night refused(String id, String title) {
        return new Night(id, title).room(Address.RADIO_RELAY, State.STOPPED).at(8, What.CANT_REACH_RELAY)
            .at(9, What.REFUSES_ADDRESS).at(10, What.DECK_PLAY, "REACHES");
    }

    /** The doubt ends with the first report of an address the room didn't hold, or with sound on the relay. */
    private static void theDoubtEnds() {
        new Night("CH2", "a second favourite opens and plays over the first, then is stopped in the app")
            .sounding().at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED").at(12, What.MUSIC_HEARD)
            .at(18, What.APP_STOP).hears(300, 0, Sound.SILENT);
        new Night("CH3", "as CH2, an hour later someone goes back to the first in the app and stops it")
            .sounding().at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED").at(12, What.MUSIC_HEARD)
            .at(3600, What.APP_PLAY, "RADIO_RELAY").at(3660, What.APP_STOP).hears(4200, 0, Sound.SILENT);
        new Night("CH5", "the same favourite pressed again as it plays, heard, then stopped in the app")
            .sounding().at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(12, What.MUSIC_HEARD)
            .at(12, What.APP_STOP).hears(300, 0, Sound.SILENT);
        new Night("CH6", "as CH5 on the station's own address: the one quick stop at most, then silence")
            .room(Address.RADIO_DIRECT, State.PLAYING).at(10, What.PLAY_FAVOURITE, "RADIO_DIRECTLY ANSWERED")
            .at(12, What.MUSIC_HEARD).at(12, What.APP_STOP).at(60, What.APP_STOP).hears(300, 1, Sound.SILENT);
    }

    /** A sounding room; a second favourite is pressed, and the speaker can't reach the relay for it. */
    private static Night pressedOver(String id, String title) {
        return new Night(id, title).sounding().at(9, What.CANT_REACH_RELAY)
            .at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED");
    }

    private static Night stoppedThenTheOther(String id, String title) {
        return new Night(id, title).room(Address.RADIO_RELAY, State.STOPPED)
            .at(10, What.PLAY_FAVOURITE, "SECOND ANSWERED").at(11, What.LATE_REPORT, "RADIO_RELAY STOPPED");
    }
}
