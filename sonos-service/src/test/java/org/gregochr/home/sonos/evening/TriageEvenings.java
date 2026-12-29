package org.gregochr.home.sonos.evening;

import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.What;

/** Evenings from the triage of "never came back" (section 18). */
final class TriageEvenings {

    private TriageEvenings() {
    }

    static void tell() {
        overAnUnheardRelay("TR1", "a second favourite times out, then the relay drops the room's listener")
            .at(20, What.LISTENER_LOST, "WRITE_STUCK").hears(300, 1, Sound.SECOND_STATION);
        overAnUnheardRelay("TR2", "as TR1, but the room's listener stays and gets audio").hears(300, 0, Sound.RADIO);
        overAnUnheardRelay("TR3", "as TR1, the first restore refused, the next taken")
            .at(19, What.REFUSES_ADDRESS).at(20, What.LISTENER_LOST, "WRITE_STUCK").at(45, What.TAKES_LOADS)
            .hears(300, 2, Sound.SECOND_STATION);
        overAnUnheardRelay("TR5", "paused on the deck, then what it said before the pause is told late, in a row")
            .at(20, What.DECK_PAUSE, "REACHES").at(20, What.LATE_REPORT, "RADIO_RELAY STOPPED")
            .at(20, What.LATE_REPORT, "RADIO_RELAY TRANSITIONING").at(20, What.LATE_REPORT, "RADIO_RELAY PLAYING")
            .hears(300, 0, Sound.SILENT);
        new Night("TR4", "paused on the deck, its report lost; play on the deck, no answer, never lands")
            .sounding().unreported(10, What.DECK_PAUSE, "REACHES").at(20, What.DECK_PLAY, "TIMES_OUT")
            .hears(300, 1, Sound.RADIO);
        backPaused();
        pauseBesideARestore();
    }

    /** Section 10: a pause accepted is in the memory at once, so nothing is decided past it. */
    private static void pauseBesideARestore() {
        new Night("TR7", "the station fails; a pause is accepted between the read and the restore it would send")
            .sounding().at(10, What.STATION_DIES).between(20, What.PAUSE_QUEUED, "PLAYING")
            .at(30, What.QUEUED_PAUSE_RUNS, "REACHES").hears(300, 0, Sound.SILENT);
        new Night("TR8", "as TR7, but the pause is accepted just after the restore was sent")
            .sounding().at(10, What.STATION_DIES).at(21, What.PAUSE_QUEUED, "PLAYING")
            .at(21, What.STATION_RECOVERS).at(30, What.QUEUED_PAUSE_RUNS, "REACHES").hears(300, 1, Sound.SILENT);
    }

    /** Section 17: back from a spell saying it is paused, which nobody did. */
    private static void backPaused() {
        away("PB1", "out of reach 2 min, back paused on our address").at(130, What.BACK, "PAUSED")
            .hears(400, 1, Sound.RADIO);
        away("PB2", "as PB1, back after 11 min").at(670, What.BACK, "PAUSED").hears(900, 0, Sound.SILENT);
        away("PB3", "as PB1, paused on the deck while away").at(60, What.DECK_PAUSE, "NEVER_REACHES")
            .at(130, What.BACK, "PAUSED").hears(400, 0, Sound.SILENT);
        away("PB4", "as PB1, back opening, then playing, then paused").at(130, What.BACK, "TRANSITIONING")
            .at(131, What.MUSIC_HEARD).at(135, What.APP_PAUSE).hears(400, 0, Sound.SILENT);
        away("PB5", "as PB1, back paused on an album").at(130, What.BACK, "PAUSED ALBUM")
            .hears(400, 0, Sound.SILENT);
        away("PB6", "as PB1, but stopped").at(130, What.BACK, "STOPPED").hears(400, 1, Sound.RADIO);
    }

    private static Night away(String id, String title) {
        return new Night(id, title).sounding().at(10, What.AWAY);
    }

    /** A sounding room; a second favourite is pressed, and the call times out and never lands. */
    private static Night overAnUnheardRelay(String id, String title) {
        return new Night(id, title).sounding().at(10, What.PLAY_FAVOURITE, "SECOND TIMES_OUT");
    }
}
