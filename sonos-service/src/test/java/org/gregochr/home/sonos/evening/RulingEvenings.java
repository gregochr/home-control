package org.gregochr.home.sonos.evening;

import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.What;

/** Evenings of the rulings at the second recheck, each under the name of its finding. */
final class RulingEvenings {

    private RulingEvenings() {
    }

    private static Night overAlbum(String id, String title) {
        return new Night(id, title).room(Address.ALBUM, State.PLAYING)
            .at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT");
    }

    static void tell() {
        overAlbum("S1", "a favourite over an album, the speaker dies; the news of it comes after the room was let go")
            .at(10, What.AWAY, "UNTOLD 12").unreported(20, What.BACK, "STOPPED").hears(300, 1, Sound.RADIO);
        overAlbum("S2", "as S1, the speaker lost only after the read that found it stopped on the album")
            .unreported(20, What.APP_STOP, "").at(80, What.AWAY).at(90, What.BACK, "STOPPED")
            .hears(300, 0, Sound.SILENT);
        new Night("KE2", "a favourite chosen in a sounding room, the speaker drops three seconds later")
            .sounding().at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.AWAY).at(20, What.BACK, "STOPPED")
            .hears(300, Evening.ANY, Sound.RADIO);
        lostReport();
    }

    /** Section 14: a lost report leaves a gap, and the next one is thrown away for a full read. */
    private static void lostReport() {
        unreportedPause("GP2", "paused at the speaker, that report lost; at the next event a read finds it paused")
            .at(18, What.SAYS_PLAYING).at(30, What.AWAY).at(60, What.BACK, "STOPPED").hears(300, 0, Sound.SILENT);
        unreportedPause("GP3", "as GP2, but the read fails and nothing more is told: the speaker check finds it paused")
            .at(18, What.NEXT_READ_FAILS).at(18, What.SAYS_PLAYING).at(40, What.SPEAKER_CHECK).at(50, What.AWAY)
            .at(80, What.BACK, "STOPPED").hears(300, 0, Sound.SILENT);
        new Night("GP7", "back from a spell, our load out: a doubted PLAYING, then paused at the speaker").sounding()
            .at(10, What.AWAY).at(60, What.BACK, "STOPPED").at(61, What.NEXT_SEND_TIMES_OUT)
            .at(75, What.LATE_REPORT, "RADIO_RELAY PLAYING UNNAMED").unreported(78, What.APP_PAUSE, "")
            .at(80, What.SPEAKER_CHECK).hears(300, 1, Sound.SILENT);
    }

    private static Night unreportedPause(String id, String title) {
        return new Night(id, title).sounding().unreported(10, What.APP_PAUSE, "");
    }
}
