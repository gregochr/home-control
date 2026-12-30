package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;

import java.time.Duration;
import java.util.Map;
import java.util.function.Supplier;

import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Sound;

/**
 * A room of an evening: its speaker as it is, what its listener has had, and what the service knows of it. Every time
 * is a second of the evening.
 */
final class EveningRoom {

    static final String KEY = "radio";
    private static final long LONG_AGO = -3600;
    private static final Map<Address, Sound> ELSE = Map.of(Address.ALBUM, Sound.ALBUM, Address.LINE_IN,
        Sound.LINE_IN, Address.TV, Sound.TV, Address.OTHER_DIRECT, Sound.OTHER_STATION);
    /** How long a speaker plays on once no audio comes. */
    static final int BUFFER = 20;

    final int number;
    int leader;
    Address address;
    Restore.Doing doing;
    Restore.Doing said;
    /** What the service was last told it does (LastTold): by a report on its arrival, or a check's or gap's read. */
    Restore.Doing told;
    boolean reachable = true;
    /** Back from a spell and not yet checked: the first check answered reads in full, whatever it finds. */
    boolean unreadSinceSpell;
    /** Whether the service was told it is offline and has had no check answered since (PlayerHealth). */
    boolean markedOffline;
    /** When it was last marked offline or back: it is checked often for a while from then. */
    long quickFrom = LONG_AGO;
    /** Whether a sign of life from it while marked offline asks for a check, and when one last did. */
    boolean askNow;
    long askedAt = LONG_AGO;
    boolean listener;
    long connectedAt = LONG_AGO;
    long lastAudio = LONG_AGO;
    /** How many reports it has sent. */
    private long reports;
    /** When it was last seen playing its station's own address. */
    long seenPlaying = LONG_AGO;
    boolean cantReach;
    boolean opening;
    long openFrom;
    boolean refuses;
    /** Whether the last load sent was a restore. */
    boolean restored;
    /** Whether a load for a dead station leaves it stopped, never seen opening. */
    boolean deadStands;
    /** Whether the next read gets no answer. */
    boolean readFails;
    boolean sendFails;
    boolean sendTimesOut;
    boolean sendsTimeOutTaken;
    Long lingerUntil;
    Address landing;
    /** The number of the load still out. */
    long out;
    /** The number of the shell's own load last sent to this room. */
    private long restore;
    Restore.Ended ending = Restore.Ended.NONE;
    Long deafSince;
    /** Until when the relay has not judged a loss it has had. */
    long untoldUntil = LONG_AGO;
    final Book book;
    /** How often the room had been told of when last asked about: while it is the same, a wait is slept. */
    int asked = -1;
    /** The press that waits in the queue. */
    long queued;
    long waitUntil;
    EveningRoom heir;
    long notBefore;
    int failures;

    EveningRoom(int number, Book book) {
        this.number = number;
        this.book = book;
    }

    String name() {
        return Integer.toString(number);
    }

    RoomFacts facts() {
        return book.of(name());
    }

    /** Whether the room has sound now, as a press finds it. */
    boolean sounds(boolean stationAlive, long second) {
        boolean flowing = relay(address) ? listener && second - lastAudio <= 1 : direct(address) && stationAlive;
        return reachable && doing == PLAYING && flowing;
    }

    static long at(long second) {
        return Duration.ofSeconds(second).toNanos();
    }

    static boolean relay(Address address) {
        return address == Address.RADIO_RELAY || address == Address.SECOND_RELAY;
    }

    static boolean direct(Address address) {
        return address == Address.RADIO_DIRECT || address == Address.SECOND_DIRECT;
    }

    static String key(Address address) {
        return address == Address.SECOND_RELAY || address == Address.SECOND_DIRECT ? "second" : KEY;
    }

    static Address ownOf(String key) {
        return "second".equals(key) ? Address.SECOND_DIRECT : Address.RADIO_DIRECT;
    }

    private static String name(Address address) {
        return address == Address.EMPTY ? "" : address.name();
    }

    private static Restore.Loaded loaded(Address address) {
        return direct(address) ? Restore.Loaded.DIRECT : Restore.Loaded.RELAY;
    }

    static boolean radio(Address address) {
        return relay(address) || direct(address);
    }

    /** What a read of the speaker shows now; one told to fail shows nothing. */
    Restore.Observation observation() {
        boolean answers = reachable && !readFails;
        readFails = false;
        return answers ? observation(address, doing) : Restore.Observation.none();
    }

    /** What a speaker holding this and doing this is to the debt there is now. */
    private Restore.Observation observation(Address holds, Restore.Doing shows) {
        Restore.Owed owed = facts().owed();
        boolean same = owed == null || key(holds).equals(owed.key());
        return new Restore.Observation(name(holds), same && relay(holds), same && direct(holds), relay(holds), shows);
    }

    /** What the relay has seen since the debt's {@code from}. */
    Restore.Evidence heard(boolean stationAlive) {
        Restore.Owed owed = facts().owed();
        long from = owed == null ? RoomFacts.NEVER : owed.from();
        boolean joined = at(connectedAt) >= from;
        boolean sent = at(lastAudio) >= from;
        // Per connection: what an earlier one had, even hours ago, says nothing of this one.
        boolean toThisOne = sent && lastAudio >= connectedAt;
        return new Restore.Evidence(from, joined, joined && toThisOne, sent, listener, listener && toThisOne,
            stationAlive && listener && toThisOne, ending);
    }

    long tell(RoomEvent event, long second) {
        return book.tell(name(), event, second);
    }

    /** What the shell did, told before the room is asked again. */
    void tellOwn(RoomEvent event, long second) {
        book.tellOwn(name(), event, second);
    }

    void report(boolean stationAlive, long second) {
        report(stationAlive, second, false);
    }

    /** A report; {@code first} says it is a new subscription's first. */
    void report(boolean stationAlive, long second, boolean first) {
        if (!reachable) {
            reportLost();
            return;
        }
        final Restore.Doing was = said;
        final long wasSeen = seenPlaying;
        final long sent = ++reports;
        // It played until this look, if the last one found it playing.
        if (direct(address) && (doing == PLAYING || said == PLAYING)) {
            seenPlaying = second;
        }
        said = doing;
        // What the speaker said is fixed now; what it is to the debt is judged when the service takes it in.
        book.report(name(), seen(address, doing, !book.namesNoAddress(), stationAlive, second, first), second, () -> {
            // The service was never told this, unless it has said something since.
            if (sent == reports) {
                said = was;
                seenPlaying = wasSeen;
            }
        });
    }

    /** A change the speaker reports and the service never gets. */
    void reportLost() {
        book.lost(name());
    }

    /**
     * A report sent earlier, of what the speaker then held and did, reaching the service only now. {@code named}
     * says it names that address; one that doesn't is given the one last known.
     */
    void lateReport(Address holds, Restore.Doing shows, boolean named, boolean stationAlive, long second) {
        book.tell(name(), seen(holds, shows, named, stationAlive, second, false), second);
    }

    /**
     * The service is told of its new group, after a leaving. The leaving's own STOPPED on the address left is not told
     * ({@code stop} 0), told just before that (1), or just after (2).
     */
    void regroups(int stop, Address left, boolean stationAlive, RoomEvent group, long second) {
        ownStop(stop == 1, left, stationAlive, second);
        tell(group, second);
        ownStop(stop == 2, left, stationAlive, second);
    }

    private void ownStop(boolean told, Address left, boolean stationAlive, long second) {
        if (told) {
            book.atOnce(name(), seen(left, Restore.Doing.STOPPED, true, stationAlive, second, false).get(), second);
        }
    }

    /** A report as it is when the service takes it in. */
    private Supplier<RoomEvent> seen(Address holds, Restore.Doing shows, boolean named, boolean stationAlive,
            long second, boolean first) {
        return () -> {
            Address is = named ? holds : lastKnown(holds);
            Restore.Observation at = observation(is, shows);
            Restore.Observation seen = new Restore.Observation(at.address(), at.relayed(), at.direct(), at.anyRelay(),
                shows, named);
            return new RoomEvent.Seen(seen, heard(stationAlive),
                RoomEvent.From.REPORT, first ? at(second) : RoomFacts.NEVER);
        };
    }

    private Address lastKnown(Address otherwise) {
        String known = facts().address();
        return known == null ? otherwise : known.isEmpty() ? Address.EMPTY : Address.valueOf(known);
    }

    void drop(Restore.Ended how) {
        if (listener) {
            listener = false;
            ending = how;
        }
    }

    void connect(boolean stationAlive, long second) {
        if (!cantReach && relay(address)) {
            listener = true;
            connectedAt = second;
            lastAudio = stationAlive ? second : lastAudio;
            if (said == PLAYING && stationAlive) {
                Address holds = address;
                Restore.Doing shows = doing;
                book.tell(name(), () -> new RoomEvent.SoundBegins(observation(holds, shows), heard(stationAlive)),
                    second);
            }
        }
    }

    void judge(Restore.Cause cause, long judgement, long since, boolean stationAlive, long second) {
        book.tell(name(), judgement, new RoomEvent.Judged(cause, at(since), key(address), name(address),
            loaded(address),
            sound(stationAlive, second)), second);
    }

    long sent(By by, Address target, long pressedAt, long second) {
        restored = by == By.RESTORE;
        // A restore is decided on a read made as it goes.
        Restore.Owed owed = by == By.RESTORE ? facts().owed() : null;
        RoomEvent load = new RoomEvent.LoadSent(by, key(target), name(target), loaded(target), name(address),
            doing == PLAYING, pressedAt, at(second));
        if (by != By.RESTORE) {
            return tell(load, second);
        }
        restore = book.tellOwn(name(), load, second);
        return restore;
    }

    void answered(long load, Restore.Delivery how, boolean failed, long second) {
        answer(load, new RoomEvent.Answered(load, how, failed), second);
    }

    /** The speaker refused the address itself: it holds what it held (section 3). */
    void refusedTheAddress(long load, long second) {
        answer(load, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, true, true), second);
    }

    private void answer(long load, RoomEvent.Answered answer, long second) {
        if (load == restore) {
            book.tellOwn(name(), load, answer, second);
        } else {
            book.tell(name(), load, answer, second);
        }
    }

    /** The connection a speaker that went away had lingers, and then is dropped. */
    void lingers(long second) {
        if (lingerUntil != null && second >= lingerUntil) {
            lingerUntil = null;
            drop(Restore.Ended.STUCK);
        }
    }

    /** What becomes of the loads sent to this speaker, from now or of the one still out. */
    void sends(Evening.What what, long second) {
        switch (what) {
            case NEXT_SEND_FAILS -> sendFails = true;
            case SEND_ANSWERED -> answered(out, Restore.Delivery.ANSWERED, false, second);
            case SEND_NEVER_ARRIVED -> answered(out, null, false, second);
            case NEXT_SEND_TIMES_OUT -> sendTimesOut = true;
            case REFUSES_ADDRESS -> refuses = true;
            case SENDS_TIME_OUT_TAKEN -> sendsTimeOutTaken = true;
            case TAKES_LOADS -> refuses = false;
            case DEAD_STANDS -> deadStands = true;
            default -> throw new IllegalArgumentException("not of a send: " + what);
        }
    }

    /** An album's load goes out, and certainly never reaches the speaker. */
    void albumNeverReaches(long second) {
        answered(tell(new RoomEvent.OtherPlayed(), second), null, false, second);
    }

    /** A plain play goes out: a load of the station it holds, or of what else it holds. */
    long plainPlay(long pressedAt, long second) {
        if (!radio(address)) {
            return tell(new RoomEvent.OtherPlayed(), second);
        }
        return tell(new RoomEvent.PlainPlay(key(address), name(address), loaded(address), pressedAt), second);
    }

    /** When it last had sound, as who tells of a loss knows it. */
    long sound(boolean stationAlive, long second) {
        if (relay(address)) {
            return lastAudio == LONG_AGO ? RoomFacts.NEVER : at(lastAudio);
        }
        if (direct(address) && said == PLAYING && stationAlive) {
            return at(second);
        }
        return direct(address) && seenPlaying != LONG_AGO ? at(seenPlaying) : RoomFacts.NEVER;
    }

    /**
     * The process ends, and what only its memory held with it: the relay's listeners and what each was sent
     * (relay/History), what the speakers last told it, and what its supervisor and shell kept of the room. Nothing of
     * the relay's is on disk.
     */
    void processEnds() {
        listener = false;
        connectedAt = LONG_AGO;
        lastAudio = LONG_AGO;
        ending = Restore.Ended.NONE;
        lingerUntil = null;
        said = null;
        told = null;
        seenPlaying = LONG_AGO;
        deafSince = null;
        failures = 0;
        notBefore = 0;
        waitUntil = 0;
        asked = -1;
        heir = null;
    }

    /** The group's stream goes on to whoever leads it now: what was said, and told, of it. */
    void takesWord(EveningRoom leaver) {
        said = leaver.said;
        told = leaver.told;
    }

    /** A read of the probe's found it so at {@code second}: that has now been told. */
    void probed(long second, Restore.Observation seen) {
        told = seen.doing();
        said = seen.doing();
        if (seen.direct() && seen.doing() == PLAYING) {
            seenPlaying = second;
        }
    }

    void offline(boolean stationAlive, long second) {
        offline(stationAlive, second, 0);
    }

    /** Stamped now, and told {@code untold} seconds later. */
    void offline(boolean stationAlive, long second, long untold) {
        RoomEvent lost = new RoomEvent.Offline(key(address), radio(address) ? name(address) : null, loaded(address),
            said, sound(stationAlive, second));
        if (untold == 0) {
            tell(lost, second);
        } else {
            book.untold(name(), lost, second, second + untold);
        }
    }

    void closing(boolean stationAlive, long second) {
        tell(new RoomEvent.Closing(key(address), radio(address) ? name(address) : null, loaded(address),
            sound(stationAlive, second)), second);
    }

    /** What the room sounds: from a dead station, only while its buffer lasts. */
    Sound hears(long second, boolean stationAlive, boolean buffered) {
        if (!reachable || doing != PLAYING) {
            return Sound.SILENT;
        }
        if (radio(address)) {
            boolean audible = relay(address) ? second - lastAudio < BUFFER : stationAlive || buffered;
            Sound station = KEY.equals(key(address)) ? Sound.RADIO : Sound.SECOND_STATION;
            return audible ? station : Sound.SILENT;
        }
        return ELSE.getOrDefault(address, Sound.SILENT);
    }
}
