package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.Set;
import java.util.function.Predicate;

import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * The world of a random story: two rooms' speakers, two stations, the relay's judgements, and the {@link Diary} of
 * what happened in each room, asked the three checks of version 3, section 11, at every send.
 */
abstract class HouseholdWorld implements ShellWorld {

    static final long HOUR = 3600;
    static final List<Address> RADIO = List.of(Address.RADIO_RELAY, Address.SECOND_RELAY,
        Address.RADIO_DIRECT, Address.SECOND_DIRECT);

    /** A timed-out call that may still arrive. */
    record Landing(EveningRoom room, Address address, long due, long sent, boolean restore) {
    }

    final long seed;
    /**
     * Each purpose draws its own sequence, from the seed and its name, so that a new kind of draw for one leaves the
     * others' stories as they were.
     */
    enum Draw { SCENARIO, REPORTS, ANSWERS, LANDINGS, TELLING, SELF_STOP, RELEASE }

    /** What a targeted run draws thickly (section 13), or nothing. */
    enum Aim { NONE, STALE_CALL, SELF_STOP, RELEASE }

    /** A station that has opened on its own address and will stop by itself. */
    private record Stopping(Address address, long due) {
    }

    private final Map<Draw, SplittableRandom> draws = new EnumMap<>(Draw.class);
    /** What the steps of the world draw from: the answers' own while a call of ours is out. */
    Draw scene = Draw.SCENARIO;
    final Map<Integer, EveningRoom> rooms = new HashMap<>();
    final Map<Integer, Diary> diaries = new HashMap<>();
    final Book book = new Book();
    final EveningShell shell = new EveningShell(this);
    final Map<String, Boolean> alive = new HashMap<>(Map.of("radio", true, "second", true));
    final Map<String, Long> diedAt = new HashMap<>(Map.of("radio", 0L, "second", 0L));
    final Map<EveningRoom, Long> judgedDeath = new HashMap<>();
    private final Set<Landing> overtaken = new HashSet<>();
    /** The calls whose address has been seen playing while they were still to land. */
    private final Set<Landing> seenThere = new HashSet<>();
    final List<Landing> landings = new ArrayList<>();
    /** The rooms whose load shutdown sent and could not be sure of. */
    final Set<EveningRoom> undelivered = new HashSet<>();
    final Set<String> excused;
    long t;
    int slow = 3;
    Aim aim = Aim.NONE;
    /** How often the service was stopped or killed and started again. */
    int releases;
    /** Plain plays of a station's own address with no debt, which check 4 is not asked of: counted apart. */
    int plainOnOwn;
    private final Map<EveningRoom, Stopping> stopping = new HashMap<>();
    /** When a speaker that came back still opening is through with it. */
    final Map<EveningRoom, Long> settling = new HashMap<>();
    long judgements;
    long regroupedAt = -HOUR;
    /** How late the next person's act is told, or null for as late as chance has it. */
    Integer forced;
    String wrong;
    /** Whether a call has landed later than it counts for. */
    private boolean landedLate;
    final StringBuilder log;

    HouseholdWorld(long seed, Set<String> excused, StringBuilder log) {
        this.seed = seed;
        for (Draw purpose : Draw.values()) {
            // Mixed once more: seeds apart by the generator's own step would give one sequence, shifted.
            long mixed = new SplittableRandom(seed * 1_000_003L + purpose.name().hashCode()).nextLong();
            draws.put(purpose, new SplittableRandom(mixed));
        }
        this.excused = excused;
        this.log = log;
    }

    @Override
    public long second() {
        return t;
    }

    @Override
    public boolean stationAlive(EveningRoom room) {
        return alive.get(EveningRoom.key(room.address));
    }

    @Override
    public void trace(EveningRoom room, String what) {
        if (log != null) {
            log.append(t).append(" room ").append(room.number).append(' ').append(what).append('\n');
        }
    }

    @Override
    public void read(EveningRoom room, Restore.Doing doing) {
        diaries.get(room.number).read(t, doing);
    }

    @Override
    public void restored(EveningRoom room, Fate fate) {
        Diary diary = diaries.get(room.number);
        trace(room, "restore " + fate + " cause " + (room.facts().owed() == null ? "-"
            : room.facts().owed().cause()));
        String found = diary.restore(t, fate != Fate.NEVER_ARRIVED, shell.closing(),
            book.playingOnItsWay(room.name()));
        if (found != null) {
            fail(room, found);
        }
        if (shell.closing() && fate != Fate.ANSWERED) {
            undelivered.add(room);
        }
        if (fate == Fate.ANSWERED) {
            diary.trouble = null;
            diary.reached(t);
            answeredAt(room, EveningRoom.ownOf(EveningRoom.key(room.address)));
        }
        if (fate == Fate.TIMED_OUT) {
            timedOut(room, EveningRoom.ownOf(room.facts().owed() == null ? "radio" : room.facts().owed().key()));
        }
        if (fate == Fate.TIMED_OUT && room.doing != STOPPED) {
            lands(room, EveningRoom.ownOf(room.facts().owed() == null ? "radio" : room.facts().owed().key()), true);
        }
    }

    int late(RoomEvent event) {
        if (forced != null) {
            return forced;
        }
        boolean fromOutside = event instanceof RoomEvent.Seen || event instanceof RoomEvent.SoundBegins
            || event instanceof RoomEvent.Judged || event instanceof RoomEvent.Offline;
        int by = fromOutside && chance(Draw.TELLING, 6) ? 1 + next(Draw.TELLING, 25) : 0;
        // The service's own read is known to it before it decides (section 12): drawn for, and not held.
        return event instanceof RoomEvent.Seen seen && seen.from() == RoomEvent.From.READ ? 0 : by;
    }

    void arrived(Told told) {
        Diary diary = diaries.get(Integer.parseInt(told.room()));
        // Seen playing there: the call's address is used up.
        if (told.what() instanceof RoomEvent.Seen seen && seen.seen().doing() == PLAYING) {
            RADIO.stream().filter(address -> address.name().equals(seen.seen().address())).forEach(diary::usedUp);
        }
        if (told.what() instanceof RoomEvent.Answered answer && answer.how() != null) {
            diary.movingSeen = false;
            diary.answerSeq = told.at().seq();
        } else if (told.what() instanceof RoomEvent.Seen report && told.at().seq() > diary.answerSeq
                && (report.seen().doing() == PLAYING || report.seen().doing() == TRANSITIONING)) {
            diary.movingSeen = true;
        }
    }

    int next(Draw purpose, int bound) {
        return draws.get(purpose).nextInt(bound);
    }

    int next(int bound) {
        return next(scene, bound);
    }

    <T> T one(Draw purpose, List<T> of) {
        return of.get(next(purpose, of.size()));
    }

    <T> T one(List<T> of) {
        return one(scene, of);
    }

    boolean chance(Draw purpose, int in) {
        return next(purpose, in) == 0;
    }

    boolean chance(int in) {
        return chance(scene, in);
    }

    /** Time passes between two steps: mostly a little, sometimes past every limit, sometimes hours. */
    void pass() {
        int kind = next(20);
        if (kind < 9) {
            advance(next(6));
        } else if (kind < 16) {
            advance(5 + next(40));
        } else if (kind < 19) {
            advance(60 + next(600));
        } else {
            advance(700);
            t += HOUR * (1 + next(4));
            advance(1);
        }
    }

    void advance(int seconds) {
        for (int i = 0; i < seconds && wrong == null; i++) {
            t++;
            book.deliver(t);
            world();
            leaders().forEach(shell::tick);
        }
    }

    List<EveningRoom> leaders() {
        return rooms.values().stream().filter(room -> room.leader == room.number).toList();
    }

    /** What happens with no one's doing. */
    void world() {
        for (Landing landing : List.copyOf(landings)) {
            if (t >= landing.due() && landing.room().reachable) {
                landings.remove(landing);
                land(landing);
            }
        }
        for (EveningRoom room : rooms.values()) {
            if (room.lingerUntil != null && t >= room.lingerUntil) {
                room.lingerUntil = null;
                drop(room, Restore.Ended.STUCK);
            }
            opens(room);
            stops(room);
            settles(room);
            starves(room);
            if (room.listener && stationAlive(room)) {
                room.lastAudio = t;
            }
        }
        for (EveningRoom room : leaders()) {
            watch(room);
            diaries.get(room.number).shows(t, room.address, room.doing);
            landings.stream().filter(landing -> landing.room() == room && playsAt(room, landing.address()))
                .forEach(seenThere::add);
            listenTo(room);
        }
    }

    /** Whether the world could play what check 4 waits for. */
    boolean able(EveningRoom room, Diary diary) {
        boolean taking = !room.refuses && !room.sendFails && !room.sendTimesOut && !room.sendsTimeOutTaken;
        return room.reachable && taking && t - regroupedAt > 0
            && (diary.wanted() == null || alive.get(diary.wanted()));
    }

    /** What a room that leads sounds, and whether it has been left silent too long. */
    private void listenTo(EveningRoom room) {
        Diary diary = diaries.get(room.number);
        if (room.doing == PLAYING) {
            overtake(room, room.address);
        }
        if (sounding(room)) {
            diary.sounds(t, room.address, room.connectedAt);
            diary.hears(t, EveningRoom.key(room.address));
        }
        String found = diary.forgotten(t, able(room, diary), audible(room), slow);
        if (found != null) {
            fail(room, found);
        }
    }

    /** The story's first fault. The cause is for whoever reads it: no check looks at it. */
    private void fail(EveningRoom room, String found) {
        if (wrong == null) {
            wrong = "seed " + seed + " at " + t + " room " + room.number + " (" + (room.facts().owed() == null ? "-"
                : room.facts().owed().cause()) + "): " + found + (landedLate ? " [a call landed past 10 min]" : "");
        }
    }

    /** Whether anything at all comes out of the room. */
    private boolean audible(EveningRoom room) {
        return room.doing == PLAYING && (sounding(room) || !EveningRoom.radio(room.address)
            && room.address != Address.EMPTY);
    }

    /** A later load of the address was answered. */
    void answeredAt(EveningRoom room, Address address) {
        overtake(room, address);
        diaries.get(room.number).usedUp(address);
    }

    void timedOut(EveningRoom room, Address address) {
        diaries.get(room.number).timedOut(t, address);
    }

    /** The address is used up (section 2): a landing of an earlier call now looks like anyone's stop. */
    void overtake(EveningRoom room, Address address) {
        passed(landing -> landing.room() == room && landing.address() == address);
    }

    /** A new run knows nothing of the last one's calls. */
    void overtakeAll() {
        diaries.values().forEach(Diary::usedUp);
        passed(landing -> true);
    }

    private void passed(Predicate<Landing> which) {
        for (Landing landing : List.copyOf(landings)) {
            if (which.test(landing) && !overtaken.contains(landing)) {
                Landing now = aim != Aim.STALE_CALL ? landing
                    : new Landing(landing.room(), landing.address(), t + 1 + next(Draw.LANDINGS, 15), landing.sent(),
                        landing.restore());
                landings.set(landings.indexOf(landing), now);
                overtaken.add(now);
            }
        }
    }

    boolean sounding(EveningRoom room) {
        return EveningRoom.radio(room.address) && room.reachable && room.doing == PLAYING && stationAlive(room)
            && (EveningRoom.direct(room.address) || room.listener);
    }

    void drop(EveningRoom room, Restore.Ended how) {
        if (room.listener && how == Restore.Ended.STUCK) {
            diaries.get(room.number).failed("our relay dropped the listener");
        }
        room.drop(how);
    }

    private static boolean playsAt(EveningRoom room, Address address) {
        return room.reachable && room.doing == PLAYING && room.address == address;
    }

    void land(Landing landing) {
        EveningRoom room = landing.room();
        trace(room, "a timed-out call lands " + landing.address());
        boolean played = seenThere.remove(landing) || playsAt(room, landing.address());
        // A call that a later one has passed is mostly lost, not merely late.
        boolean stale = aim == Aim.STALE_CALL;
        if (overtaken.contains(landing) && (stale ? chance(Draw.LANDINGS, 10) : !chance(Draw.LANDINGS, 4))) {
            overtaken.remove(landing);
            return;
        }
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = landing.address();
        room.doing = STOPPED;
        room.opening = false;
        diaries.get(room.number).usedUp(landing.address());
        if (!landing.restore()) {
            diaries.get(room.leader).allowed(t);
        }
        // What the call overwrites can be read no more.
        diaries.get(room.number).shows(t, room.address, room.doing);
        boolean passedBy = overtaken.remove(landing);
        if (t - landing.sent() >= Diary.OWED_FOR) {
            landedLate = true;
            diaries.get(room.leader).excuseSilence("a timed-out call that lands more than 10 minutes after its send");
        } else if (passedBy || played) {
            diaries.get(room.leader).excuseSilence(
                Diary.STALE + " that nothing could know for ours: its address used up, or a new run");
        }
        room.report(stationAlive(room), t);
    }

    void lands(EveningRoom room, Address address) {
        lands(room, address, false);
    }

    private void lands(EveningRoom room, Address address, boolean restore) {
        if (aim == Aim.STALE_CALL) {
            // Spread over both sides of the 10 minutes it counts, unless something passes it first.
            int where = next(Draw.LANDINGS, 4);
            long after = where == 0 ? 590 + next(Draw.LANDINGS, 10)
                : where == 1 ? 600 + next(Draw.LANDINGS, 10) : 5 + next(Draw.LANDINGS, 656);
            landings.add(new Landing(room, address, t + after, t, restore));
            return;
        }
        if (chance(Draw.LANDINGS, 3)) {
            return;
        }
        // As they would really be: nine in ten within 15 s, one in ten within 2 min, one in a hundred later.
        int kind = next(Draw.LANDINGS, 100);
        long after = kind < 90 ? 1 + next(Draw.LANDINGS, 15) : kind < 99 ? 16 + next(Draw.LANDINGS, 105)
            : 121 + next(Draw.LANDINGS, 540);
        landings.add(new Landing(room, address, t + after, t, restore));
    }

    /** A speaker fetching a dead station itself plays its buffer out, or gives up opening it, then stops. */
    void starves(EveningRoom room) {
        if (room.reachable && EveningRoom.direct(room.address)
                && (room.doing == PLAYING || room.doing == TRANSITIONING) && !stationAlive(room)
                && t - diedAt.get(EveningRoom.key(room.address)) >= EveningRoom.BUFFER) {
            starvesInTheDiary(room, diaries.get(room.number));
            room.doing = STOPPED;
            room.opening = false;
            room.report(false, t);
        }
    }

    /** What a station dying under a speaker is, to the story. */
    private void starvesInTheDiary(EveningRoom room, Diary diary) {
        // Seen opening after a restore, this stop can't be told from a person's (N4).
        if (room.restored && !diary.movingSeen && diary.quickStopGone(t)) {
            diary.excuseSilence("a station dead after a press whose quick stop is used up, nothing seen moving");
        } else if (room.restored && room.said != STOPPED) {
            diary.excuseSilence("a station dead under a restore that was seen opening");
        }
        if (diary.theirs(room.address)) {
            // Something chosen that stops by itself is their silence, after a spell (section 3).
            diary.wantsNothing();
        }
    }

    void opens(EveningRoom room) {
        boolean due = room.opening && room.reachable && !room.refuses && t - room.openFrom >= slow;
        if (!due || !stationAlive(room)) {
            return;
        }
        room.opening = false;
        boolean selfStop = drawsSelfStop(room);
        if (selfStop && chance(Draw.SELF_STOP, 2)) {
            stopsByItself(room);
        } else if (!EveningRoom.relay(room.address) || !room.cantReach) {
            room.connect(true, t);
            room.doing = PLAYING;
            room.report(true, t);
            if (selfStop) {
                stopping.put(room, new Stopping(room.address, t + 1 + next(Draw.SELF_STOP, 10)));
            }
        }
    }

    /** About one load in a hundred, assumed: only on its own address, where the speaker alone knows it ended. */
    private boolean drawsSelfStop(EveningRoom room) {
        return EveningRoom.direct(room.address)
            && (aim == Aim.SELF_STOP ? !chance(Draw.SELF_STOP, 10) : chance(Draw.SELF_STOP, 100));
    }

    /** One that came back still opening ends playing, stopped or holding nothing. */
    private void settles(EveningRoom room) {
        Long due = settling.get(room);
        if (due == null || t < due || !room.reachable) {
            return;
        }
        settling.remove(room);
        if (room.doing != TRANSITIONING || room.opening) {
            return;
        }
        int ends = next(3);
        if (ends == 0 && (stationAlive(room) || !EveningRoom.radio(room.address))) {
            room.doing = PLAYING;
            room.connect(stationAlive(room), t);
        } else {
            room.doing = STOPPED;
            room.address = ends == 2 ? Address.EMPTY : room.address;
            if (diaries.get(room.number).theirs(room.address)) {
                // Back going on something that is not ours, its end is theirs (section 3).
                diaries.get(room.number).wantsNothing();
            }
        }
        trace(room, "settles " + room.doing + " " + room.address);
        room.report(stationAlive(room), t);
    }

    /** A station that played for a moment stops by itself, if the speaker is still on it. */
    private void stops(EveningRoom room) {
        Stopping due = stopping.get(room);
        if (due == null || t < due.due()) {
            return;
        }
        stopping.remove(room);
        if (room.reachable && room.address == due.address() && room.doing == PLAYING) {
            stopsByItself(room);
        }
    }

    private void stopsByItself(EveningRoom room) {
        trace(room, "the station stops by itself");
        room.doing = STOPPED;
        room.report(stationAlive(room), t);
        diaries.get(room.number).excuseSilence("a station that opens and stops by itself with a report");
    }

    /** A station that has been dead for 10 s under a room that says it is on it is judged failed, once. */
    private void watchStation(EveningRoom room) {
        String key = EveningRoom.key(room.address);
        boolean on = room.said == PLAYING || room.said == TRANSITIONING;
        if (!alive.get(key) && on && t - diedAt.get(key) >= 10 && !diedAt.get(key).equals(judgedDeath.get(room))) {
            judgedDeath.put(room, diedAt.get(key));
            judge(room, Restore.Cause.STATION_FAILED, t);
        }
    }

    /** What the service's tick judges of a room on the relay. */
    void watch(EveningRoom room) {
        boolean relayed = room.reachable && EveningRoom.relay(room.address);
        if (relayed) {
            watchStation(room);
        }
        if (!relayed || room.listener || room.said != PLAYING) {
            room.deafSince = null;
        } else if (room.deafSince == null) {
            room.deafSince = t;
        } else if (t - room.deafSince == 30) {
            judge(room, Restore.Cause.LISTENER_LOST, room.deafSince);
        }
    }

    void judge(EveningRoom room, Restore.Cause cause, long since) {
        trace(room, "judged " + cause);
        if (cause == Restore.Cause.STATION_FAILED) {
            diaries.get(room.number).failed("our station failed");
        }
        room.judge(cause, ++judgements, since, stationAlive(room), t);
    }
}
