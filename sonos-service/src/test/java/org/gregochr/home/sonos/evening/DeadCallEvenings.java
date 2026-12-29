package org.gregochr.home.sonos.evening;

import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.What;

/** Evenings of a call that had no answer: what may still land, and a speaker that dies with it out. */
final class DeadCallEvenings {

    private DeadCallEvenings() {
    }

    private static Night evening(String id, String title) {
        return new Night(id, title);
    }

    static void tell() {
        fromTheUnansweredAddress();
        diesWithTheCallOut();
        backFromASpell();
    }

    /** R1 to R5 of the spell: whose a stop is once the speaker is back goes by the address it is on. */
    private static void backFromASpell() {
        awayAndBackWithTheAlbum("SR1", "a Roam away while the relay played, back with an album, stopped in the app")
            .at(165, What.APP_STOP).hears(300, 0, Sound.SILENT);
        awayAndBackWithTheAlbum("SR2", "as SR1, the report of the stop lost")
            .unreported(165, What.APP_STOP, "").hears(300, 0, Sound.SILENT);
        pressedOverTheAlbum("SR3", "a favourite pressed over an album, the Roam dies; back playing it, stopped")
            .at(130, What.BACK, "PLAYING ALBUM").at(135, What.APP_STOP).hears(300, 0, Sound.SILENT);
        pressedOverTheAlbum("SR4", "as SR3, back with the old album stopped at its first word")
            .at(130, What.BACK, "STOPPED ALBUM").hears(300, 1, Sound.RADIO);
        evening("SR5", "back opening our dead connection, which then runs out").sounding().at(100, What.AWAY)
            .at(160, What.BACK, "TRANSITIONING").at(165, What.GIVES_UP).hears(300, 1, Sound.RADIO);
    }

    private static Night awayAndBackWithTheAlbum(String id, String title) {
        return evening(id, title).sounding().at(100, What.AWAY).at(160, What.BACK, "PLAYING ALBUM");
    }

    private static Night pressedOverTheAlbum(String id, String title) {
        return evening(id, title).room(Address.ALBUM, State.PLAYING).at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT")
            .at(11, What.AWAY);
    }

    private static void fromTheUnansweredAddress() {
        unanswered("U1", "a call to the own address times out; hours later our quiet swap goes there")
            .at(3610, What.SWAPS).hears(3900, 0, Sound.SILENT);
        unanswered("U2", "as U1, no swap: the call lands after an hour").at(3610, What.SEND_LANDS, "")
            .hears(3900, 0, Sound.SILENT);
    }

    /** A call to the station's own address times out, the station is started in the app, and the speaker goes. */
    private static Night unanswered(String id, String title) {
        return evening(id, title).quiet().at(10, What.PLAY_FAVOURITE, "RADIO_DIRECTLY TIMES_OUT")
            .at(12, What.APP_PLAY, "RADIO_RELAY").at(100, What.AWAY).at(3600, What.BACK, "STOPPED");
    }

    private static void diesWithTheCallOut() {
        dies("Q1", "a quiet Roam, a favourite pressed; it dies with the call out, back after 2 min holding nothing")
            .at(130, What.BACK, "STOPPED EMPTY").hears(300, 1, Sound.RADIO);
        dies("Q2", "as Q1, back after 11 min").at(670, What.BACK, "STOPPED EMPTY").hears(900, 0, Sound.SILENT);
        dies("Q3", "as Q1, paused on the deck meanwhile, refused").at(60, What.DECK_PAUSE, "NEVER_REACHES")
            .at(130, What.BACK, "STOPPED EMPTY").hears(300, 0, Sound.SILENT);
        dies("Q4", "as Q1, back playing something chosen in the app")
            .at(130, What.BACK, "PLAYING OTHER_DIRECT").hears(300, 0, Sound.OTHER_STATION);
        evening("Q5", "as Q1, but the call was refused at once as offline and never sent").quiet()
            .at(9, What.AWAY).at(10, What.PLAY_FAVOURITE, "RADIO SENT").at(10, What.SEND_NEVER_ARRIVED)
            .at(130, What.BACK, "STOPPED EMPTY").hears(300, 0, Sound.SILENT);
    }

    /** A favourite pressed in a quiet room, whose speaker goes while the call is out, which ends unanswered. */
    private static Night dies(String id, String title) {
        return evening(id, title).quiet().at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").at(11, What.AWAY);
    }
}
