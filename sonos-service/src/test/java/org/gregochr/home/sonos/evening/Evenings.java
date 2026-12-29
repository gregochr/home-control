package org.gregochr.home.sonos.evening;

import static org.gregochr.home.sonos.evening.Evening.ANY;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.What;

/** The acceptance evenings of PR 220: what people hear. */
public final class Evenings {

    private static final List<Evening> ALL = new ArrayList<>();

    static {
        wrongOnVersion1();
        rightOnVersion1();
        stillRightOnVersion1();
        fromTheSecondReview();
        moreFromTheSecondReview();
        fromTheRecheck();
        moreFromTheRecheck();
        lastAlive();
        heirOfAnAbsentLeader();
        deadStation();
        fromTheCoreReview();
        fromTheSwap();
        fromTheUnansweredAddress();
        diesWithTheCallOut();
        siblingsOfX1();
        fromTheSecondLens();
    }

    private Evenings() {
    }

    /**
     * All of them.
     *
     * @return the evenings
     */
    public static List<Evening> all() {
        return List.copyOf(ALL);
    }

    static void add(Evening evening) {
        ALL.add(evening);
    }

    private static Night evening(String id, String title) {
        return new Night(id, title);
    }

    /** A leader and a member of its group, both on an album and stopped. */
    private static Night pair(String id, String title) {
        return evening(id, title).room(1, Address.ALBUM, State.STOPPED, 1).room(2, Address.ALBUM, State.STOPPED, 1);
    }

    private static void wrongOnVersion1() {
        evening("A", "radio replaces an album, the album picked again in the app before PLAYING")
            .room(Address.ALBUM, State.PLAYING).at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(12, What.APP_PLAY, "ALBUM").hears(120, 0, Sound.ALBUM);
        evening("B", "a favourite over an album times out; the station started in the app at its own address")
            .room(Address.ALBUM, State.PLAYING).at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT")
            .at(12, What.APP_PLAY, "RADIO_DIRECT").hears(120, 0, Sound.RADIO);
        evening("C", "relay sounding for hours; the station dies on us").sounding().at(10, What.STATION_DIES)
            .at(25, What.STATION_RECOVERS).hears(60, 1, Sound.RADIO);
        evening("C2", "the same, heard as the speaker's buffer runs out").sounding().at(10, What.STATION_DIES)
            .at(25, What.STATION_RECOVERS).hears(31, 1, Sound.RADIO);
        evening("D1", "out of reach 3 min, back stopped, play pressed 5 s before").sounding().at(100, What.AWAY)
            .at(275, What.DECK_PLAY, "NEVER_REACHES").at(280, What.BACK, "STOPPED").hears(400, 1, Sound.RADIO);
        evening("D2", "out of reach 20 s, back stopped, the first restore's send fails").sounding()
            .at(100, What.AWAY).at(119, What.NEXT_SEND_FAILS).at(120, What.BACK, "STOPPED")
            .hears(400, 2, Sound.RADIO);
        evening("E1", "a release, room sounding on the relay").sounding().at(10, What.SHUTDOWN)
            .hears(60, 1, Sound.RADIO);
        evening("E2", "a release, room owed and not yet due").quiet().at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(12, What.SHUTDOWN).hears(60, 1, Sound.RADIO);
        evening("F", "moved, the speaker connects, stopped in the app before PLAYING, report lost")
            .room(Address.RADIO_DIRECT, State.PLAYING).at(20, What.MOVE, "ANSWERED").at(22, What.SPEAKER_CONNECTS)
            .unreported(23, What.APP_STOP, "").hears(120, 0, Sound.SILENT);
        pair("G1", "the owed room's leader leaves for something else; the others keep the music")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.LEAVE_GROUP, "OTHER_DIRECT PLAYING")
            .hears(120, 1, Sound.OTHER_STATION, Sound.RADIO);
        pair("G2", "the owed room's leader leaves a group of three, stopped, still showing our address")
            .room(3, Address.ALBUM, State.STOPPED, 1).at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(13, What.LEAVE_GROUP, "RADIO_RELAY STOPPED").hears(120, 1, Sound.SILENT, Sound.RADIO, Sound.RADIO);
    }

    private static void rightOnVersion1() {
        evening("1a", "paused on the deck, then the listener is lost").sounding().at(10, What.DECK_PAUSE, "REACHES")
            .at(20, What.LISTENER_LOST, "CLIENT_CLOSED").hears(200, 0, Sound.SILENT);
        evening("1b", "paused on the deck, then the station dies").sounding().at(10, What.DECK_PAUSE, "REACHES")
            .at(20, What.STATION_DIES).hears(200, 0, Sound.SILENT);
        evening("K3", "back from away, the restore fails, a pause finds the room silent").sounding()
            .at(100, What.AWAY).at(105, What.NEXT_SEND_FAILS).at(110, What.BACK, "STOPPED")
            .at(112, What.DECK_PAUSE, "REACHES").hears(400, 0, Sound.SILENT);
        evening("O1", "a press still out as the speaker goes away, and it never arrived").sounding()
            .at(100, What.PLAY_FAVOURITE, "SECOND SENT").at(103, What.AWAY).at(105, What.SEND_NEVER_ARRIVED)
            .at(280, What.BACK, "STOPPED").hears(600, ANY, Sound.RADIO);
        evening("O11", "away, an album pressed that never reaches the speaker, back stopped").sounding()
            .at(100, What.AWAY).at(110, What.DECK_ALBUM_NEVER_REACHES).at(200, What.BACK, "STOPPED")
            .hears(600, ANY, Sound.RADIO);
        evening("1c", "paused on the deck, then a release").sounding().at(10, What.DECK_PAUSE, "REACHES")
            .at(20, What.SHUTDOWN).hears(60, 0, Sound.SILENT);
        evening("2a", "paused in the app, then the station dies").sounding().at(10, What.APP_PAUSE)
            .at(20, What.STATION_DIES).hears(200, 0, Sound.SILENT);
        evening("2b", "paused on the speaker, then the listener is lost").sounding().at(10, What.APP_PAUSE)
            .at(20, What.LISTENER_LOST, "CLIENT_CLOSED").hears(200, 0, Sound.SILENT);
        evening("3a", "stopped in the app after the music was heard").sounding().at(10, What.APP_STOP)
            .at(20, What.STATION_DIES).hears(200, 0, Sound.SILENT);
        evening("3b", "stopped on the speaker, then the listener is lost").sounding().at(10, What.APP_STOP)
            .at(11, What.LISTENER_LOST, "CLIENT_CLOSED").hears(200, 0, Sound.SILENT);
        evening("4a", "a quick stop 20 s after a press never seen playing").quiet().at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(30, What.APP_STOP).at(32, What.STATION_OPENS)
            .hears(300, 2, Sound.RADIO);
        evening("4b", "a quick stop, then a second one").quiet().at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(30, What.APP_STOP).at(45, What.APP_STOP)
            .at(46, What.STATION_OPENS).hears(300, ANY, Sound.SILENT);
        evening("4c", "a stop 31 s after the press").quiet().at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(41, What.APP_STOP).at(43, What.STATION_OPENS)
            .hears(300, ANY, Sound.SILENT);
        evening("5", "offline while playing, pause then play, both refused, back at 3 min").sounding()
            .at(100, What.AWAY).at(110, What.DECK_PAUSE, "NEVER_REACHES").at(115, What.DECK_PLAY, "NEVER_REACHES")
            .at(280, What.BACK, "STOPPED").hears(400, 1, Sound.RADIO);
        evening("6", "offline while playing, play then pause, both refused").sounding().at(100, What.AWAY)
            .at(110, What.DECK_PLAY, "NEVER_REACHES").at(115, What.DECK_PAUSE, "NEVER_REACHES")
            .at(280, What.BACK, "STOPPED").hears(400, 0, Sound.SILENT);
        evening("7", "offline while silent, play refused").room(Address.RADIO_RELAY, State.STOPPED)
            .at(100, What.AWAY).at(110, What.DECK_PLAY, "NEVER_REACHES").at(280, What.BACK, "STOPPED")
            .hears(400, 0, Sound.SILENT);
        owedThenChosen("8a", "another station in the app while owed", Address.ALBUM, Address.OTHER_DIRECT,
            Sound.OTHER_STATION);
        owedThenChosen("8b", "an album in the app while owed", Address.TV, Address.ALBUM, Sound.ALBUM);
        owedThenChosen("8c", "line-in while owed", Address.ALBUM, Address.LINE_IN, Sound.LINE_IN);
        owedThenChosen("8d", "the TV while owed", Address.ALBUM, Address.TV, Sound.TV);
    }

    private static void stillRightOnVersion1() {
        evening("9", "the same station in the app after an answered relay load").quiet().at(10, What.STATION_SLOW, "8")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(15, What.APP_PLAY, "RADIO_DIRECT")
            .hears(300, 0, Sound.RADIO);
        evening("10a", "away 20 s, back playing with audio").sounding().at(100, What.AWAY)
            .at(120, What.BACK, "PLAYING").hears(300, 0, Sound.RADIO);
        evening("10b", "away 3 min, back playing with audio").sounding().at(100, What.AWAY)
            .at(280, What.BACK, "PLAYING").hears(400, 0, Sound.RADIO);
        evening("11", "away 11 min, back stopped").sounding().at(100, What.AWAY).at(760, What.BACK, "STOPPED")
            .hears(900, 0, Sound.SILENT);
        evening("12", "a station that never recovers").quiet().at(5, What.STATION_DIES)
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").hears(900, 5, Sound.SILENT);
        evening("13", "another room joins an owed leader that still leads").quiet().quiet()
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").of(12, 2, What.JOIN, "1")
            .hears(120, 1, Sound.RADIO, Sound.RADIO);
        evening("14a", "a release with the room paused").sounding().at(10, What.APP_PAUSE).at(20, What.SHUTDOWN)
            .hears(60, 0, Sound.SILENT);
        evening("14b", "a release with the room stopped").sounding().at(10, What.APP_STOP).at(20, What.SHUTDOWN)
            .hears(60, 0, Sound.SILENT);
        evening("15a", "a new run first hears STOPPED").room(Address.RADIO_RELAY, State.STOPPED)
            .at(5, What.NEW_RUN).hears(200, 0, Sound.SILENT);
        evening("15b", "a new run first hears PAUSED").room(Address.RADIO_RELAY, State.PAUSED).at(5, What.NEW_RUN)
            .hears(200, 0, Sound.SILENT);
        evening("15c", "a new run first hears PLAYING").sounding().at(5, What.NEW_RUN)
            .hears(200, 1, Sound.RADIO);
        evening("16", "pause on the deck between the read and the send").quiet().at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").between(12, What.DECK_PAUSE, "REACHES")
            .at(100, What.STATION_OPENS).hears(300, 0, Sound.SILENT);
    }

    private static void owedThenChosen(String id, String title, Address before, Address chosen, Sound sound) {
        evening(id, title).room(before, State.STOPPED).at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(14, What.STATION_OPENS)
            .unreported(15, What.APP_PLAY, chosen.name()).hears(300, 0, sound);
    }

    private static void fromTheSecondReview() {
        evening("H1", "fine for an hour, listener lost, still says PLAYING").sounding()
            .at(10, What.LISTENER_LOST, "CLIENT_CLOSED").hears(120, 1, Sound.RADIO);
        evening("H2", "the listener dropped as stuck, then STOPPED").sounding()
            .at(10, What.LISTENER_LOST, "WRITE_STUCK").at(10, What.GIVES_UP).hears(120, 1, Sound.RADIO);
        evening("H3", "the speaker closed the connection itself and reads STOPPED, report lost").sounding()
            .at(10, What.LISTENER_LOST, "CLIENT_CLOSED").unreported(11, What.APP_STOP, "")
            .hears(200, 0, Sound.SILENT);
        evening("I", "pressed again on the relay, the old connection gets a buffer, the new load fails").sounding()
            .at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").at(11, What.AUDIO_ONCE)
            .hears(200, 1, Sound.RADIO);
        evening("I2", "pressed again, the old connection's PLAYING is reported, then it reads stopped").sounding()
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(11, What.SAYS_PLAYING)
            .unreported(12, What.GIVES_UP, "").hears(200, 1, Sound.RADIO);
        evening("J", "album replaced, chosen again and paused, then its own play").room(Address.ALBUM, State.PLAYING)
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(12, What.APP_PLAY, "ALBUM").at(13, What.APP_PAUSE)
            .at(20, What.DECK_PLAY, "REACHES").hears(120, 0, Sound.ALBUM);
        evening("K1", "the toggle waits, the speaker stops, the toggle runs as play and brings no sound").sounding()
            .at(10, What.TOGGLE_QUEUED, "PLAYING").at(11, What.GIVES_UP).at(11, What.CANT_REACH_RELAY)
            .at(12, What.QUEUED_PLAY_RUNS).hears(120, 1, Sound.RADIO);
        evening("K2", "a pause refused while owed, the speaker never away; then play").quiet()
            .at(10, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(12, What.DECK_PAUSE, "NEVER_REACHES").at(20, What.DECK_PLAY, "NEVER_REACHES")
            .at(25, What.STATION_OPENS).hears(300, ANY, Sound.RADIO);
        pair("L", "the owed leader is taken out and reads empty; the other leads")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.LEAVE_GROUP, "EMPTY STOPPED")
            .hears(120, 1, Sound.SILENT, Sound.RADIO);
        pair("O4", "a leader leaves with a load out; the heir is later stopped in the app")
            .at(10, What.PLAY_FAVOURITE, "RADIO SENT").at(11, What.LEAVE_GROUP, "EMPTY STOPPED")
            .at(12, What.SEND_ANSWERED).of(23, 2, What.APP_STOP, "").hears(300, ANY, Sound.SILENT, Sound.SILENT);
        evening("M1", "play pressed on a stopped relay address, the speaker never connects")
            .room(Address.RADIO_RELAY, State.STOPPED).at(5, What.CANT_REACH_RELAY)
            .at(10, What.DECK_PLAY, "REACHES").hears(120, 1, Sound.RADIO);
        evening("M2", "play pressed at 8:15 of an open debt and it ran, no sound").quiet()
            .at(10, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(505, What.DECK_PLAY, "REACHES").at(620, What.STATION_OPENS).hears(900, ANY, Sound.RADIO);
    }

    private static void moreFromTheSecondReview() {
        evening("M3", "paused on our address, play pressed, that call times out")
            .room(Address.RADIO_RELAY, State.PAUSED).at(10, What.DECK_PLAY, "TIMES_OUT").hears(200, ANY, Sound.RADIO);
        evening("N", "a failed station whose address the speaker refuses for 10 minutes").sounding()
            .at(5, What.REFUSES_ADDRESS).at(10, What.STATION_DIES).at(40, What.GIVES_UP)
            .at(700, What.STATION_RECOVERS).hears(1500, 5, Sound.SILENT);
        evening("O", "loaded directly, plays at 3 s, stopped in the app at 4 s, report lost").quiet()
            .at(10, What.PLAY_FAVOURITE, "RADIO_DIRECTLY ANSWERED").at(13, What.MUSIC_HEARD)
            .unreported(14, What.APP_STOP, "").hears(300, 0, Sound.SILENT);
        evening("P", "play pressed while the read is out, the read finds an earlier stop").sounding()
            .at(10, What.LISTENER_LOST, "CLIENT_CLOSED").unreported(11, What.APP_STOP, "")
            .between(12, What.DECK_PLAY, "NEVER_REACHES").hears(200, 1, Sound.RADIO);
        evening("Q", "the speaker connects between the read and the send").quiet().at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").between(12, What.MUSIC_HEARD, "")
            .hears(200, 0, Sound.RADIO);
        evening("R1", "a move times out, plays on, the address lands 2 min later and stops it")
            .room(Address.RADIO_DIRECT, State.PLAYING).at(20, What.MOVE, "TIMES_OUT").at(140, What.SEND_LANDS, "")
            .hears(400, 1, Sound.RADIO);
        evening("R2", "a direct load times out, a relay load is answered, then the direct one lands").quiet()
            .at(10, What.PLAY_FAVOURITE, "RADIO_DIRECTLY TIMES_OUT").at(20, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(22, What.MUSIC_HEARD).at(60, What.SEND_LANDS).hears(300, 1, Sound.RADIO);
        evening("S", "the speaker cannot reach the relay, the person pauses, plays an hour later").quiet()
            .at(5, What.CANT_REACH_RELAY).at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(20, What.DECK_PAUSE, "REACHES").at(3620, What.DECK_PLAY, "REACHES").hears(3900, ANY, Sound.RADIO);
        evening("T", "a slow station, 25 s to open, loaded directly").quiet().at(5, What.STATION_SLOW, "25")
            .at(10, What.PLAY_FAVOURITE, "RADIO_DIRECTLY ANSWERED").at(35, What.MUSIC_HEARD)
            .hears(120, 0, Sound.RADIO);
        evening("U", "switched off and on, reads an empty address").sounding().at(100, What.AWAY)
            .at(200, What.BACK, "STOPPED EMPTY").hears(400, 1, Sound.RADIO);
        evening("V", "a release 3 s after a play").quiet().at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(13, What.SHUTDOWN).hears(60, 1, Sound.RADIO);
    }

    private static void fromTheRecheck() {
        evening("W1", "play pressed in a room that sounds on the relay, the connection kept").sounding()
            .at(10, What.DECK_PLAY, "REACHES").hears(200, 0, Sound.RADIO);
        evening("W2a", "a release begins, stopped in the app before the hand-back").sounding().at(10, What.SHUTDOWN)
            .at(10, What.APP_STOP).hears(60, 0, Sound.SILENT);
        evening("W2b", "the same, the report lost").sounding().at(10, What.SHUTDOWN)
            .unreported(10, What.APP_STOP, "").hears(60, 0, Sound.SILENT);
        evening("W3", "a restore times out, the speaker still says PLAYING with nobody connected").sounding()
            .at(10, What.LISTENER_LOST, "CLIENT_CLOSED").at(30, What.NEXT_SEND_TIMES_OUT)
            .hears(200, ANY, Sound.RADIO);
        evening("W4", "stopped in the app while a restore is still opening").quiet().at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(45, What.APP_STOP).at(60, What.STATION_OPENS)
            .hears(300, 1, Sound.SILENT);
        evening("W4b", "stopped at 3 s before anyone connected, restored, stopped again at 12 s").quiet()
            .at(10, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.APP_STOP)
            .at(22, What.APP_STOP).at(30, What.STATION_OPENS).hears(300, 1, Sound.SILENT);
        evening("X1", "listener dropped as stuck, restored and answered, stopped in the app while it opens")
            .sounding().at(10, What.LISTENER_LOST, "WRITE_STUCK").at(11, What.APP_STOP).hears(200, 1, Sound.SILENT);
        evening("X2", "a move of a sounding room times out, play pressed and refused, the old address found stopped")
            .room(Address.RADIO_DIRECT, State.PLAYING).at(10, What.MOVE, "TIMES_OUT")
            .unreported(11, What.APP_STOP, "").at(12, What.DECK_PLAY, "NEVER_REACHES").hears(200, ANY, Sound.RADIO);
        evening("X3", "pressed, never heard, pressed again, found stopped, and again after the restore").quiet()
            .at(10, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(12, What.PLAY_FAVOURITE, "RADIO ANSWERED").unreported(13, What.APP_STOP, "")
            .unreported(25, What.APP_STOP, "").at(30, What.STATION_OPENS).hears(300, 1, Sound.SILENT);
        evening("X4", "owed and no sound yet, an album chosen in the app, which ends by itself 5 minutes later").quiet()
            .at(10, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(12, What.APP_PLAY, "ALBUM").at(312, What.GIVES_UP).hears(900, 0, Sound.SILENT);
    }

    /** Last alive: a debt of a loss is as old as the room's last life, and made only within 10 minutes of it. */
    private static void lastAlive() {
        evening("L1", "quiet for 9 h, back saying PLAYING, nobody connected").room(Address.RADIO_RELAY, State.STOPPED)
            .at(32400, What.AWAY).at(32410, What.BACK, "PLAYING STALE").hears(32600, 0, Sound.SILENT);
        evening("L2", "as L1, heard until 3 min before").sounding().at(32220, What.AWAY)
            .at(32400, What.BACK, "PLAYING STALE").hears(32600, 1, Sound.RADIO);
        evening("L3", "direct for 5 h without a word, away 2 min").room(Address.RADIO_DIRECT, State.PLAYING)
            .at(18000, What.AWAY).at(18120, What.BACK, "STOPPED").hears(18300, 1, Sound.RADIO);
        evening("L4", "on the relay for 5 h, the station dies and comes back").sounding()
            .at(18000, What.STATION_DIES).at(18015, What.STATION_RECOVERS).hears(18100, 1, Sound.RADIO);
        evening("L5", "no sound for 3.5 h, says TRANSITIONING, the service shuts down")
            .room(Address.RADIO_RELAY, State.STOPPED).at(12600, What.AWAY).at(12601, What.BACK, "TRANSITIONING")
            .at(12602, What.SHUTDOWN).hears(12700, 0, Sound.SILENT);
        evening("L6", "the loss told after 9 min, the speaker taking no load until 11 min").sounding()
            .at(1, What.REFUSES_ADDRESS).at(2, What.LISTENER_LOST, "CLIENT_CLOSED 540").at(550, What.AWAY)
            .at(659, What.TAKES_LOADS).at(660, What.BACK, "STOPPED").hears(900, ANY, Sound.SILENT);
        evening("L5b", "as L5, heard until 3 min before").sounding().at(12420, What.AWAY)
            .at(12601, What.BACK, "TRANSITIONING").at(12602, What.SHUTDOWN).hears(12700, 1, Sound.RADIO);
        evening("L6b", "as L6, the speaker taking loads again within 10 min").sounding()
            .at(1, What.REFUSES_ADDRESS).at(2, What.LISTENER_LOST, "CLIENT_CLOSED 500").at(520, What.AWAY)
            .at(539, What.TAKES_LOADS).at(540, What.BACK, "STOPPED").hears(900, ANY, Sound.RADIO);
    }

    /** A group's leader goes out of reach for good, and the group regroups under another speaker. */
    private static void heirOfAnAbsentLeader() {
        regrouped("N1", "the leader goes out of reach for good, the heir stands stopped")
            .hears(90, 1, Sound.SILENT, Sound.RADIO);
        regrouped("N2", "as N1, the heir out of reach too, back after 3 min").of(30, 2, What.AWAY, "")
            .of(210, 2, What.BACK, "STOPPED").hears(300, 1, Sound.SILENT, Sound.RADIO);
    }

    private static Night regrouped(String id, String title) {
        return evening(id, title).room(1, Address.RADIO_RELAY, State.PLAYING, 1)
            .room(2, Address.RADIO_RELAY, State.PLAYING, 1).at(10, What.AWAY)
            .at(30, What.LEAVE_GROUP, "EMPTY STOPPED REST_STOPPED");
    }

    /** A restore onto a dead station: what the room says after it decides whose the stop is. */
    private static void deadStation() {
        evening("N3", "the listener lost, the station dead, the restored room never seen moving").sounding()
            .at(1, What.DEAD_STANDS).at(2, What.REBUFFERS).at(5, What.STATION_DIES).at(6, What
            .LISTENER_LOST, "WRITE_STUCK")
            .at(66, What.STATION_RECOVERS).hears(600, ANY, Sound.RADIO);
        evening("N4", "as N3, the restored room seen opening first").sounding().at(2, What.REBUFFERS).at(5, What
            .STATION_DIES)
            .at(6, What.LISTENER_LOST, "WRITE_STUCK").at(20, What.GIVES_UP).at(66, What.STATION_RECOVERS)
            .hears(600, 1, Sound.SILENT);
    }

    private static void moreFromTheRecheck() {
        evening("W5a", "away 11 min, back playing; an hour later a release").sounding().at(100, What.AWAY)
            .at(760, What.BACK, "PLAYING").at(4400, What.SHUTDOWN).hears(4460, 1, Sound.RADIO);
        evening("W5b", "away 11 min, back playing; an hour later another drop").sounding().at(100, What.AWAY)
            .at(760, What.BACK, "PLAYING").at(4400, What.LISTENER_LOST, "CLIENT_CLOSED")
            .hears(4600, 1, Sound.RADIO);
        evening("W6", "a favourite on an empty speaker times out and never lands").room(Address.EMPTY, State.STOPPED)
            .at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").hears(200, 1, Sound.RADIO);
        evening("W7", "the same speaker drops off twice in an evening").sounding().at(100, What.AWAY)
            .at(150, What.BACK, "STOPPED").at(1000, What.AWAY).at(1050, What.BACK, "STOPPED")
            .hears(1200, 2, Sound.RADIO);
        evening("W8", "back, opening on the dead connection, then stopped").sounding().at(100, What.AWAY)
            .at(200, What.BACK, "TRANSITIONING").at(203, What.GIVES_UP).hears(400, 1, Sound.RADIO);
        replacedByATimeout("W9", "an album replaced by a load that timed out; paused in the app")
            .at(100, What.DECK_PLAY, "REACHES").hears(200, 0, Sound.ALBUM);
        replacedByATimeout("W10", "the same, then the speaker drops off and returns empty").at(100, What.AWAY)
            .at(200, What.BACK, "STOPPED EMPTY").hears(400, 0, Sound.SILENT);
        evening("W11", "a failed station, every restore refused").sounding().at(5, What.REFUSES_ADDRESS)
            .at(10, What.STATION_DIES).hears(590, 5, Sound.SILENT);
        evening("W12", "a move times out; a new one is answered at 9:57, nobody connects")
            .room(Address.RADIO_DIRECT, State.PLAYING).at(15, What.MOVE, "TIMES_OUT").at(100, What.CANT_REACH_RELAY)
            .at(612, What.MOVE, "ANSWERED").hears(900, ANY, Sound.RADIO);
        pair("W13", "the group splits, a pause on the heir, then the debt arrives").at(10, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.LEAVE_GROUP, "OTHER_DIRECT PLAYING")
            .of(14, 2, What.DECK_PAUSE, "REACHES").at(15, What.STATION_OPENS)
            .hears(300, 0, Sound.OTHER_STATION, Sound.SILENT);
        pair("W14", "a pair splits, both hold our address, stopped").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(13, What.LEAVE_GROUP, "RADIO_RELAY STOPPED").hears(120, 1, Sound.RADIO, Sound.SILENT);
        evening("W15", "a station fails, plays for an hour, fails again").sounding().at(10, What.STATION_DIES)
            .at(25, What.STATION_RECOVERS).at(100, What.MOVE, "ANSWERED").at(102, What.MUSIC_HEARD)
            .at(3700, What.STATION_DIES).at(3715, What.STATION_RECOVERS).hears(3800, 2, Sound.RADIO);
        evening("W16", "stopped in the app, report lost, then a release").sounding()
            .unreported(10, What.APP_STOP, "").at(20, What.SHUTDOWN).hears(60, 0, Sound.SILENT);
    }

    /** pr220-core-review.md: M is its first lens, H its second; R are version 3's two steps of the last intent. */
    private static void siblingsOfX1() {
        evening("X1b", "as X1, the restore seen opening, then stopped in the app, the report lost").sounding()
            .at(5, What.STATION_SLOW, "999").at(10, What.LISTENER_LOST, "WRITE_STUCK")
            .unreported(12, What.APP_STOP, "").hears(200, 1, Sound.SILENT);
        favouriteLanded("X1c").unreported(22, What.APP_STOP, "").hears(300, 1, Sound.SILENT);
        favouriteLanded("X1d").at(22, What.APP_STOP).hears(300, 1, Sound.SILENT);
        evening("X1e-station", "X1b, the station failed").sounding().at(10, What.STATION_DIES)
            .unreported(45, What.APP_STOP, "").at(50, What.STATION_RECOVERS).hears(300, 1, Sound.SILENT);
        evening("X1e-reach", "X1b, out of reach").sounding().at(90, What.STATION_SLOW, "999").at(100, What.AWAY)
            .at(120, What.BACK, "STOPPED").unreported(132, What.APP_STOP, "").hears(400, 1, Sound.SILENT);
        evening("X1e-left", "X1b, left over by the last run").sounding().at(3, What.STATION_SLOW, "999")
            .at(5, What.NEW_RUN).unreported(7, What.APP_STOP, "").hears(200, 1, Sound.SILENT);
        evening("X1e-move", "X1b, a move").room(Address.RADIO_DIRECT, State.PLAYING).at(15, What.STATION_SLOW, "999")
            .at(20, What.MOVE, "ANSWERED").unreported(32, What.APP_STOP, "").hears(200, 1, Sound.SILENT);
    }

    private static Night favouriteLanded(String id) {
        return evening(id, "a favourite's call times out and lands, restored, stopped in the app while it opens")
            .quiet().at(5, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT_STOPPED");
    }

    private static void fromTheSwap() {
        swapped("Y1", "paused in the app, swapped without Play, played in the app an hour later")
            .hears(3900, 0, Sound.RADIO);
        swapped("Y2", "as Y1, then the connection is lost while it says PLAYING").at(3700, What.AWAY)
            .at(3720, What.BACK, "STOPPED").hears(4100, 1, Sound.RADIO);
        evening("Y3", "as Y1, a release between the swap and the play in the app").sounding().at(10, What.APP_PAUSE)
            .at(20, What.SWAPS).at(30, What.SHUTDOWN).at(60, What.NEW_RUN).at(3620, What.APP_PLAY, "RADIO_DIRECT")
            .hears(3900, 0, Sound.RADIO);
        swapped("Y4", "as Y1, then stopped in the app 10 s after that play").at(3630, What.APP_STOP)
            .hears(3900, 0, Sound.SILENT);
    }

    private static Night swapped(String id, String title) {
        return evening(id, title).sounding().at(10, What.APP_PAUSE).at(20, What.SWAPS)
            .at(3620, What.APP_PLAY, "RADIO_DIRECT");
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

    private static void fromTheCoreReview() {
        evening("C-M1", "a play times out, the speaker takes it and plays, a person stops it an hour later").quiet()
            .at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").at(12, What.APP_PLAY, "RADIO_RELAY")
            .at(3600, What.APP_STOP).hears(3900, 0, Sound.SILENT);
        evening("C-M2", "every restore times out, the speaker taking the address and standing stopped").quiet()
            .at(5, What.SENDS_TIME_OUT_TAKEN).at(5, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").hears(900, 5, Sound.SILENT);
        evening("C-M3a", "a pause waits, play is pressed and refused, the pause runs and leaves the speaker stopped")
            .quiet().at(5, What.STATION_SLOW, "999").at(5, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .at(10, What.PAUSE_QUEUED).at(11, What.DECK_PLAY, "NEVER_REACHES")
            .unreported(12, What.QUEUED_PAUSE_RUNS, "REACHES_STOPPED").at(14, What.STATION_OPENS)
            .hears(300, ANY, Sound.RADIO);
        evening("C-M3b", "the toggle waits, pause pressed and refused, the toggle runs as play; the listener is lost")
            .sounding().at(12, What.TOGGLE_QUEUED, "PLAYING").at(13, What.DECK_PAUSE, "NEVER_REACHES")
            .at(14, What.QUEUED_PLAY_RUNS).at(20, What.LISTENER_LOST, "CLIENT_CLOSED").hears(200, 0, Sound.SILENT);
        evening("R-1", "toggle first, pause refused, a stop at the speaker, the toggle runs; the listener is lost")
            .sounding().at(12, What.TOGGLE_QUEUED, "PLAYING").at(13, What.DECK_PAUSE, "NEVER_REACHES")
            .at(14, What.APP_STOP).at(15, What.QUEUED_PLAY_RUNS).at(20, What.LISTENER_LOST, "CLIENT_CLOSED")
            .hears(200, 0, Sound.SILENT);
        evening("C-M4", "play, then a pause refused, then the speaker stops").quiet().at(5, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(15, What.DECK_PAUSE, "NEVER_REACHES")
            .at(18, What.GIVES_UP).at(20, What.STATION_OPENS).hears(300, 0, Sound.SILENT);
        evening("C-M5", "a pause of an opening station, and a PLAYING sent before it arrives after").quiet()
            .at(5, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED")
            .unreported(13, What.DECK_PAUSE, "REACHES_STOPPED").at(13, What.SAYS_PLAYING)
            .at(20, What.STATION_OPENS).hears(300, 0, Sound.SILENT);
        evening("C-M6", "a stop found only by a read, started in the app an hour later, then the listener is lost")
            .sounding().at(10, What.LISTENER_LOST, "CLIENT_CLOSED").unreported(11, What.APP_STOP, "")
            .at(3600, What.APP_PLAY, "RADIO_RELAY").at(3700, What.LISTENER_LOST, "CLIENT_CLOSED")
            .hears(3900, 1, Sound.RADIO);
        evening("C-M8", "a quick stop, and the restore's send never arrives").quiet().at(5, What.STATION_SLOW, "999")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(29, What.NEXT_SEND_FAILS).at(30, What.APP_STOP)
            .at(32, What.STATION_OPENS).hears(300, ANY, Sound.RADIO);
        pair("C-M11", "the owed leader is taken out and reads empty; the group change is told a second later")
            .at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(13, What.LEAVE_GROUP, "EMPTY STOPPED LATE")
            .hears(120, 1, Sound.SILENT, Sound.RADIO);
    }

    private static void fromTheSecondLens() {
        evening("C-H2", "still opening, the speaker away at 4 s, back stopped a minute later").quiet()
            .at(5, What.STATION_SLOW, "999").at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED").at(14, What.AWAY)
            .at(20, What.STATION_OPENS).at(70, What.BACK, "STOPPED").hears(300, 1, Sound.RADIO);
        evening("C-H2b", "one station sounds, another pressed, that call times out as the speaker goes")
            .room(Address.SECOND_RELAY, State.PLAYING).at(100, What.PLAY_FAVOURITE, "RADIO TIMES_OUT")
            .at(100, What.AWAY).at(200, What.BACK, "STOPPED").hears(400, 1, Sound.RADIO);
        evening("C-H4", "play pressed in a sounding room, stopped in the app 4 s later").sounding()
            .at(10, What.DECK_PLAY, "REACHES").at(14, What.APP_STOP).hears(200, 0, Sound.SILENT);
        evening("C-H5", "a pause refused, the speaker rebuffers, then the listener is lost").sounding()
            .at(10, What.DECK_PAUSE, "NEVER_REACHES").at(12, What.REBUFFERS)
            .at(20, What.LISTENER_LOST, "CLIENT_CLOSED").hears(200, 0, Sound.SILENT);
        evening("C-H6", "a pause refused just before the speaker goes, then play refused, back at 3 min").sounding()
            .at(99, What.DECK_PAUSE, "NEVER_REACHES").at(100, What.AWAY).at(110, What.DECK_PLAY, "NEVER_REACHES")
            .at(280, What.BACK, "STOPPED").hears(400, 1, Sound.RADIO);
        evening("C-H8", "the relay writes into the dead connection a while; back playing, then stopped").sounding()
            .at(100, What.AWAY, "LINGERS 10").at(130, What.BACK, "PLAYING STALE").at(130, What.GIVES_UP)
            .hears(400, 1, Sound.RADIO);
        evening("C-H10", "a room paused earlier joins the one playing, which then leaves it owed").sounding()
            .room(Address.ALBUM, State.STOPPED).of(10, 2, What.DECK_PAUSE, "REACHES").of(100, 2, What.JOIN, "1")
            .at(200, What.NEXT_SEND_FAILS).at(200, What.LISTENER_LOST, "WRITE_STUCK")
            .at(201, What.LEAVE_GROUP, "OTHER_DIRECT PLAYING").hears(400, ANY, Sound.OTHER_STATION, Sound.RADIO);
        evening("C-H13", "a play times out, another station sounds, then the first one's load lands").quiet()
            .at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT").at(20, What.PLAY_FAVOURITE, "SECOND ANSWERED")
            .at(22, What.MUSIC_HEARD).at(60, What.SEND_LANDS).hears(300, ANY, Sound.SECOND_STATION);
    }

    /** An album replaced by a favourite whose load times out, the album playing on until paused in the app. */
    private static Night replacedByATimeout(String id, String title) {
        return evening(id, title).room(Address.ALBUM, State.PLAYING).at(10, What.PLAY_FAVOURITE, "RADIO TIMES_OUT")
            .at(14, What.APP_PAUSE);
    }
}
