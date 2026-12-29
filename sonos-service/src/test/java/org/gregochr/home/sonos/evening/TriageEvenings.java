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
    }

    /** A sounding room; a second favourite is pressed, and the call times out and never lands. */
    private static Night overAnUnheardRelay(String id, String title) {
        return new Night(id, title).sounding().at(10, What.PLAY_FAVOURITE, "SECOND TIMES_OUT");
    }
}
