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
    /** A timed-out call that may still arrive. */
    record Landing(EveningRoom room, Address address, long due, long sent, boolean restore) {
    }

    final long seed;
    /**
     * Each purpose draws its own sequence, from the seed and its name, so that a new kind of draw for one leaves the
     * others' stories as they were.
     */
    enum Draw {
        SCENARIO, REPORTS, ANSWERS, LANDINGS, TELLING, SELF_STOP, RELEASE, INSIDE, NAMELESS, PROBE, CHECK, GAP, RECHECK,
        LEAVE_STOP
    }

    /** A speaker check's read on its way: what it saw at the look, and how many reports had come by then. */
    private record Check(EveningRoom room, long due, long looked, Mark mark, long reports, RoomEvent.Seen seen) {
    }

    private final List<Check> checks = new ArrayList<>();

    /** What a targeted run draws thickly (section 13), or nothing. */
    enum Aim { NONE, STALE_CALL, SELF_STOP, RELEASE, INSIDE }

    private final Map<Draw, SplittableRandom> draws = new EnumMap<>(Draw.class);
    /** What the steps of the world draw from: the answers' own while a call of ours is out. */
    Draw scene = Draw.SCENARIO;
    final Map<Integer, EveningRoom> rooms = new HashMap<>();
    /** When in each round of the probe a room is asked, by its number. */
    private final Map<Integer, Integer> probedAt = new HashMap<>();
    /** The stream a read the stories have newly gained draws from as it is told, or null. */
    Draw apart;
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
        // Both drawn before anything else is drawn from that stream, so that neither shifts the other.
        for (int number = 1; number <= 2; number++) {
            probedAt.put(number, next(Draw.PROBE, Weights.PROBE_EVERY));
        }
        book.someNameNoAddress(() -> chance(Draw.NAMELESS, Weights.REPORT_NAMES_NO_ADDRESS));
        book.onGap(this::gap);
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
            overtake(room, EveningRoom.ownOf(EveningRoom.key(room.address)));
        }
        if (fate == Fate.TIMED_OUT) {
            mayStillArrive(room);
        }
    }

    private void mayStillArrive(EveningRoom room) {
        Address own = EveningRoom.ownOf(room.facts().owed() == null ? "radio" : room.facts().owed().key());
        if (room.doing != STOPPED) {
            lands(room, own, true);
        }
    }

    void arrived(Told told) {
        Diary diary = diaries.get(Integer.parseInt(told.room()));
        health(rooms.get(Integer.parseInt(told.room())), told.what());
        if (told.what() instanceof RoomEvent.Answered answer && answer.how() != null) {
            diary.movingSeen = false;
            diary.answerSeq = told.at().seq();
        } else if (told.what() instanceof RoomEvent.Seen report && told.at().seq() > diary.answerSeq
                && (report.seen().doing() == PLAYING || report.seen().doing() == TRANSITIONING)) {
            diary.movingSeen = true;
        }
    }

    /** PlayerHealth: an Offline told marks the player; a report from a marked one asks for a check at once. */
    private void health(EveningRoom room, RoomEvent what) {
        if (what instanceof RoomEvent.Offline) {
            room.markedOffline = true;
            room.quickFrom = t;
        } else if (what instanceof RoomEvent.Seen report && report.from() == RoomEvent.From.REPORT) {
            signOfLife(room);
            room.told = report.seen().doing();
        }
    }

    private void signOfLife(EveningRoom room) {
        room.askNow |= room.markedOffline;
    }

    int draw(Draw purpose, Weights.Span span) {
        return span.from() + next(purpose, span.width());
    }

    int draw(Weights.Span span) {
        return draw(scene, span);
    }

    /** Whether, and when, a leaving's own STOPPED is told: see {@link EveningRoom#regroups}. */
    int leftStop(Diary heir, boolean moved) {
        int stop = next(Draw.LEAVE_STOP, Weights.LEAVE_STOP_TOLD);
        heir.leadersStopTold(stop == 1 || moved);
        return stop;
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

    void advance(int seconds) {
        for (int i = 0; i < seconds && wrong == null; i++) {
            t++;
            book.deliver(t);
            checksArrive();
            world();
            leaders().forEach(shell::tick);
        }
    }

    List<EveningRoom> leaders() {
        return rooms.values().stream().filter(room -> room.leader == room.number).toList();
    }

    /** What a speaker does of itself. */
    abstract void speaks(EveningRoom room);

    /** What happens with no one's doing. */
    void world() {
        for (Landing landing : List.copyOf(landings)) {
            if (t >= landing.due()) {
                landings.remove(landing);
                // A speaker that is away when a call is due never gets it: nothing keeps it for its return.
                if (landing.room().reachable) {
                    land(landing);
                } else {
                    overtaken.remove(landing);
                    seenThere.remove(landing);
                }
            }
        }
        for (EveningRoom room : rooms.values()) {
            if (room.lingerUntil != null && t >= room.lingerUntil) {
                room.lingerUntil = null;
                drop(room, Restore.Ended.STUCK);
            }
            speaks(room);
            if (room.listener && stationAlive(room)) {
                room.lastAudio = t;
            }
        }
        leaders().forEach(this::probe);
        for (EveningRoom room : leaders()) {
            watch(room);
            diaries.get(room.number).shows(t, room.address, room.doing);
            landings.stream().filter(landing -> landing.room() == room && playsAt(room, landing.address()))
                .forEach(seenThere::add);
            listenTo(room);
        }
    }


    /**
     * The probe (SpeakerChecks): a transport state that differs from the last told asks for a full read, whose news
     * comes a little later, is dated at the look, and is dropped if a report came meanwhile. It then becomes the last
     * told. A player marked offline, or just back, is checked often, and at once when it gives a sign of life; its
     * first answered check brings it back and reads it in full, whatever it shows (LinkReactions.statusChanged).
     */
    private void probe(EveningRoom room) {
        boolean ordinary = t % Weights.PROBE_EVERY == probedAt.get(room.number);
        if (!checkDue(room, ordinary) || !room.reachable) {
            return;
        }
        diaries.get(room.number).checked(t);
        boolean back = room.markedOffline;
        if (back) {
            room.markedOffline = false;
            room.askNow = false;
            room.quickFrom = t;
        }
        if (room.told == room.doing && !back) {
            if (ordinary && room.said != room.doing) {
                // A report of it is still on its way: the draw there was stays, thrown away.
                draw(Draw.CHECK, Weights.CHECK_TOLD_AFTER);
            }
            return;
        }
        // The checks there have always been keep their stream; what is new draws apart.
        Draw stream = ordinary && room.said != room.doing ? Draw.CHECK : Draw.RECHECK;
        trace(room, "the probe finds " + room.doing);
        RoomEvent.Seen seen = new RoomEvent.Seen(room.observation(), room.heard(stationAlive(room)),
            RoomEvent.From.READ, RoomFacts.NEVER);
        checks.add(new Check(room, t + draw(stream, Weights.CHECK_TOLD_AFTER), t, book.mark(t),
            book.reports(room.name()), seen));
    }

    private boolean checkDue(EveningRoom room, boolean ordinary) {
        boolean asked = room.askNow && t - room.askedAt >= Weights.ASK_APART;
        if (asked) {
            room.askNow = false;
            room.askedAt = t;
        }
        long since = t - room.quickFrom;
        return ordinary || asked || since > 0 && since <= Weights.QUICK_FOR && since % Weights.QUICK_EVERY == 0;
    }

    private void checksArrive() {
        for (Check check : List.copyOf(checks)) {
            if (t < check.due()) {
                continue;
            }
            checks.remove(check);
            EveningRoom room = check.room();
            if (book.reports(room.name()) != check.reports()) {
                continue;
            }
            Diary diary = diaries.get(room.number);
            diary.read(t, check.looked(), check.seen().seen().doing(), check.mark().seq() > diary.answerSeq);
            book.tellAsOf(check.mark(), room.name(), check.seen(), t);
            room.probed(check.looked(), check.seen().seen());
        }
    }

    /** A new run has no read of the last one's on its way, and every player starts as marked offline (section 18). */
    void forgetChecks() {
        checks.clear();
        rooms.values().forEach(room -> {
            room.markedOffline = true;
            room.askNow = false;
            room.quickFrom = t;
        });
    }

    @Override
    public void readingApart(boolean is) {
        apart = is ? Draw.PROBE : null;
    }

    @Override
    public void readingAGap(boolean is) {
        apart = is ? Draw.GAP : null;
    }

    /** A report showed that one before it was lost: it tells nothing, and a full read takes its place. */
    private void gap(String name) {
        EveningRoom room = rooms.get(Integer.parseInt(name));
        signOfLife(room);
        trace(room, "a gap: read");
        shell.gapRead(room);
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
        String found = diary.forgotten(t, Checks.able(this, room, diary), Checks.audible(this, room), slow);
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


    /** A later load of the address: a landing of an earlier call now looks like anyone's stop. */
    void overtake(EveningRoom room, Address address) {
        passed(landing -> landing.room() == room && landing.address() == address);
    }

    /** A new run knows nothing of the last one's calls. */
    void overtakeAll() {
        passed(landing -> true);
    }

    private void passed(Predicate<Landing> which) {
        for (Landing landing : List.copyOf(landings)) {
            if (which.test(landing) && !overtaken.contains(landing)) {
                Landing now = aim != Aim.STALE_CALL ? landing
                    : new Landing(landing.room(), landing.address(), t + draw(Draw.LANDINGS,
                            Weights.OVERTAKEN_STALE_LANDS),
                        landing.sent(),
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
            diaries.get(room.number).failed(Excuses.DROPPED);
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
        if (overtaken.contains(landing) && (stale ? chance(Draw.LANDINGS, Weights.STALE_LOST_WHERE_AIMED)
                : !chance(Draw.LANDINGS, Weights.STALE_KEPT))) {
            overtaken.remove(landing);
            return;
        }
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = landing.address();
        room.doing = STOPPED;
        room.opening = false;
        if (!landing.restore()) {
            diaries.get(room.leader).allowed(t);
        }
        // What the call overwrites can be read no more.
        diaries.get(room.number).shows(t, room.address, room.doing);
        boolean passedBy = overtaken.remove(landing);
        String why = Excuses.landed(t - landing.sent(), passedBy, played);
        if (why != null) {
            landedLate |= why.equals(Excuses.LANDS_LATE);
            diaries.get(room.leader).excuseSilence(why);
        }
        room.report(stationAlive(room), t);
    }

    void lands(EveningRoom room, Address address) {
        lands(room, address, false);
    }

    private void lands(EveningRoom room, Address address, boolean restore) {
        long after = Weights.lands(this, aim);
        if (after >= 0) {
            landings.add(new Landing(room, address, t + after, t, restore));
        }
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
