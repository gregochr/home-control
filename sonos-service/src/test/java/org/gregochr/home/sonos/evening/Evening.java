package org.gregochr.home.sonos.evening;

import java.util.List;
import java.util.Map;

/**
 * One evening: what people, speakers, stations and the process do, second by second, and what is heard at the end.
 * Nothing here names the service's insides, so that the same data plays against the decision function and against the
 * reference model.
 *
 * <p>How the world behaves: a speaker does nothing by itself, but that one given its station's own address by the
 * service opens it in 3 s, while the station is alive, opens in time and the speaker accepts the address. A press to
 * play what a speaker holds makes it play it, on the same conditions, and a relay address only if it can reach the
 * relay. A press that loads a favourite, and a move, wait for a step. Every change a speaker makes is reported at
 * once unless the step says the report is lost.
 *
 * @param id the id in pr220-evenings.md
 * @param title what happens
 * @param start where each room begins; a room not listed does not exist
 * @param steps what happens, in order of time
 * @param endSecond when to listen
 * @param heard what each room sounds then
 * @param restores the loads with Play that neither a press nor the usual move made, or {@link #ANY}
 */
public record Evening(String id, String title, List<Start> start, List<Step> steps, int endSecond,
                      Map<Integer, Sound> heard, int restores) {

    /** Any number of restores. */
    public static final int ANY = -1;

    /** What a room sounds. */
    public enum Sound { SILENT, ALBUM, RADIO, OTHER_STATION, LINE_IN, TV }

    /** What a speaker can be loaded with. */
    public enum Address { ALBUM, RADIO_RELAY, RADIO_DIRECT, OTHER_DIRECT, LINE_IN, TV, EMPTY }

    /** What a speaker says it does. */
    public enum State { PLAYING, TRANSITIONING, PAUSED, STOPPED }

    /**
     * A room at second 0. A room that plays a relay address has been heard on it for an hour.
     *
     * @param room its number
     * @param address what it holds
     * @param state what it does
     * @param leader the room that leads its group, itself if it leads
     */
    public record Start(int room, Address address, State state, int leader) {
    }

    /** What happens. */
    public enum What {
        /** A favourite from the deck over what is there; arg: RADIO (by the relay) or RADIO_DIRECTLY, and ANSWERED,
         * TIMES_OUT (the speaker did nothing yet) or TIMES_OUT_STOPPED (it took the address and stands stopped). */
        PLAY_FAVOURITE,
        /** By now the service has moved a directly sounding room to the relay; arg: ANSWERED or TIMES_OUT. */
        MOVE,
        /** The speaker connects to the relay and is sent audio. */
        SPEAKER_CONNECTS,
        /** The speaker says PLAYING and audio reaches it. */
        MUSIC_HEARD,
        /** One more buffer goes to the connection there is, or was. */
        AUDIO_ONCE,
        /** The speaker cannot reach the relay, from now on. */
        CANT_REACH_RELAY,
        /** The speaker stops by itself. */
        GIVES_UP,
        /** A pause on the deck; arg: REACHES or NEVER_REACHES. */
        DECK_PAUSE,
        /** A plain play on the deck; arg: REACHES, NEVER_REACHES or TIMES_OUT. */
        DECK_PLAY,
        /** The deck's toggle is pressed and waits in the queue; arg: what was shown, PLAYING. */
        TOGGLE_QUEUED,
        /** The command that waits runs, as a play. */
        QUEUED_PLAY_RUNS,
        /** A play from the Sonos app or the speaker; arg: the address. */
        APP_PLAY,
        /** A pause in the app or on the speaker. */
        APP_PAUSE,
        /** A stop in the app or on the speaker. */
        APP_STOP,
        /** The station gives no more audio, on either address. */
        STATION_DIES,
        /** It gives audio again. */
        STATION_RECOVERS,
        /** A station takes this many seconds to open from now on. */
        STATION_SLOW,
        /** It opens at once again. */
        STATION_OPENS,
        /** The speaker is unreachable. */
        AWAY,
        /** It is back; arg: its state, and optionally its address. */
        BACK,
        /** The next load the service sends certainly never reaches the speaker. */
        NEXT_SEND_FAILS,
        /** The speaker refuses every load from now on. */
        REFUSES_ADDRESS,
        /** A load that timed out arrives now: its address is there, and the speaker stopped. */
        SEND_LANDS,
        /** The relay drops the speaker's connection; arg: CLIENT_CLOSED or WRITE_STUCK. */
        LISTENER_LOST,
        /** The service is stopped cleanly. */
        SHUTDOWN,
        /** A new run starts, knowing nothing. */
        NEW_RUN,
        /** The room joins the group of the room in arg. */
        JOIN,
        /** The room leaves its group, showing the address and state in arg; the next room leads what is left. */
        LEAVE_GROUP
    }

    /** When in its second a step happens. */
    public enum Anchor {
        /** At the second. */
        AT_SECOND,
        /** Between the service's read of a speaker and the send that follows, the first such from that second. */
        BETWEEN_READ_AND_SEND
    }

    /**
     * One step.
     *
     * @param second when
     * @param room which room
     * @param what what happens
     * @param arg words of the step's own, space separated
     * @param reportLost whether the service is told nothing of the speaker's change
     * @param anchor when in the second
     */
    public record Step(int second, int room, What what, String arg, boolean reportLost, Anchor anchor) {
    }
}
