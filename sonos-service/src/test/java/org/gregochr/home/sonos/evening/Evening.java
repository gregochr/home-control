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
 * once unless the step says the report is lost. A
 * lost report leaves a gap in the subscription's SEQ: the next one that arrives tells nothing, and a full read of the
 * speaker takes its place.
 *
 * <p>When a speaker falls silent: it is heard only while audio reaches it. After its station dies, or the relay drops
 * its connection, it plays out its buffer and is silent 20 s later; it goes on saying what it said, and only a step
 * changes that. A speaker on a station's own address whose station is dead is silent the same way, and sounds again
 * if it still says PLAYING when the station recovers; one on the relay sounds again only with a connection.
 *
 * @param id the id in pr220-evenings.md
 * @param title what happens
 * @param start where each room begins; a room not listed does not exist
 * @param steps what happens, in order of time
 * @param endSecond when to listen
 * @param heard what each room sounds then
 * @param restores the loads with Play the service sent of its own, those no press and no usual move made,
 *     delivered or not; or {@link #ANY}
 */
public record Evening(String id, String title, List<Start> start, List<Step> steps, int endSecond,
                      Map<Integer, Sound> heard, int restores) {

    /** Any number of restores. */
    public static final int ANY = -1;

    /** What a room sounds. */
    public enum Sound { SILENT, ALBUM, RADIO, OTHER_STATION, LINE_IN, TV, SECOND_STATION }

    /** What a speaker can be loaded with. */
    public enum Address {
        ALBUM, RADIO_RELAY, RADIO_DIRECT, OTHER_DIRECT, LINE_IN, TV, EMPTY,
        /** A second favourite of the household's, by the relay. */
        SECOND_RELAY,
        /** The second favourite at its own address. */
        SECOND_DIRECT
    }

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
        /** A favourite from the deck over what is there; arg: RADIO (by the relay), RADIO_DIRECTLY or SECOND (the
         * second favourite, by the relay), and ANSWERED, TIMES_OUT (the speaker did nothing yet) or
         * TIMES_OUT_STOPPED (it took the address and stands stopped), or SENT (the call is still out). */
        PLAY_FAVOURITE,
        /** By now the service has moved a directly sounding room to the relay; arg: ANSWERED or TIMES_OUT. */
        MOVE,
        /** The speaker connects to the relay and is sent audio. */
        SPEAKER_CONNECTS,
        /** The speaker says PLAYING and audio reaches it. */
        MUSIC_HEARD,
        /** One more buffer goes to the connection there was, which is then closed. */
        AUDIO_ONCE,
        /** The speaker says PLAYING, of what it played before: nothing new connects. */
        SAYS_PLAYING,
        /** The speaker cannot reach the relay, from now on. */
        CANT_REACH_RELAY,
        /** The speaker stops by itself. */
        GIVES_UP,
        /** A pause on the deck; arg: REACHES, NEVER_REACHES, or REACHES_STOPPED (it leaves the speaker saying
         * STOPPED, as a radio pause may). */
        DECK_PAUSE,
        /** A plain play on the deck; arg: REACHES, NEVER_REACHES or TIMES_OUT. */
        DECK_PLAY,
        /** The deck's toggle is pressed and waits in the queue; arg: what was shown, PLAYING. */
        TOGGLE_QUEUED,
        /** The command that waits runs, as a play. */
        QUEUED_PLAY_RUNS,
        /** A pause on the deck is pressed and waits in the queue. */
        PAUSE_QUEUED,
        /** The pause that waits runs; arg: REACHES or REACHES_STOPPED, as for DECK_PAUSE. */
        QUEUED_PAUSE_RUNS,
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
        /** The speaker says TRANSITIONING and then PLAYING of what it plays: it is filling its buffer again. */
        REBUFFERS,
        /** The speaker is unreachable. The relay goes on writing into its connection for 10 s before it drops it as
         * stuck, or for the seconds given after the word LINGERS. With the word UNTOLD the service stamps the loss now
         * and is told it only the seconds given later. */
        AWAY,
        /** It is back; arg: its state, and optionally its address, or STALE: it says PLAYING on the connection it
         * had and fetches nothing. */
        BACK,
        /** The next load the service sends certainly never reaches the speaker. */
        NEXT_SEND_FAILS,
        /** An album pressed on the deck that certainly never reaches the speaker. */
        DECK_ALBUM_NEVER_REACHES,
        /** The load of the last favourite answered SENT ends now: the speaker answered it. */
        SEND_ANSWERED,
        /** The load of the last favourite answered SENT ends now: it certainly never reached the speaker. */
        SEND_NEVER_ARRIVED,
        /** The next load the service sends times out, and the speaker does nothing with it. */
        NEXT_SEND_TIMES_OUT,
        /** The speaker refuses every load from now on. */
        REFUSES_ADDRESS,
        /** Every load the service sends from now on times out, the speaker taking the address and standing
         * stopped. */
        SENDS_TIME_OUT_TAKEN,
        /** A load that timed out arrives now: its address is there, and the speaker stopped. */
        SEND_LANDS,
        /** From now on, while the station is dead, a load with Play is answered and the speaker stands stopped,
         * never seen opening. */
        DEAD_STANDS,
        /** The speaker takes loads again. */
        TAKES_LOADS,
        /** The relay drops the speaker's connection; arg: CLIENT_CLOSED or WRITE_STUCK, and optionally how many
         * seconds later the loss is told, if it is judged only then. */
        LISTENER_LOST,
        /** The service gives the room the station's own address for the relay's, without Play. */
        SWAPS,
        /** A clean stop begins; what it does of its own, it does at the end of that second. */
        SHUTDOWN,
        /** A report the speaker sent before what has happened since arrives only now; arg: the address and state
         * it tells, and with a third word UNNAMED it names no address. */
        LATE_REPORT,
        /** The next read of the speaker gets no answer. */
        NEXT_READ_FAILS,
        /** The 60 s speaker check asks: a state that differs from the last told is read. */
        SPEAKER_CHECK,
        /** A new run starts, knowing nothing. */
        NEW_RUN,
        /** The room joins the group of the room in arg. */
        JOIN,
        /** The room leaves its group, showing the address and state in arg; the next room leads what is left. With a
         * third word LATE the service is told of the group change a second after the speaker's own report. 
         * A third word REST_STOPPED: the rest of the group stands stopped under its new leader. */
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
