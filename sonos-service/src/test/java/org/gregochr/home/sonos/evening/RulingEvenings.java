package org.gregochr.home.sonos.evening;

import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.What;

/** Evenings of the rulings at the second recheck, each under the name of its finding. */
final class RulingEvenings {

    private RulingEvenings() {
    }

    static void tell() {
        new Night("KE2", "a favourite chosen in a sounding room, the speaker drops three seconds later")
            .sounding().at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.AWAY).at(20, What.BACK, "STOPPED")
            .hears(300, Evening.ANY, Sound.RADIO);
    }
}
