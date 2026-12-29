package org.gregochr.home.sonos.command;

import java.util.Set;
import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.List;

import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * A random evening, or several, in two rooms with two stations: speakers that stop, drop off and come back, reports
 * that are lost or told late, calls that time out and land, quiet swaps, regroupings, hours in which nothing happens.
 * The service is an {@link EveningShell}, which asks {@link Restore#decide} and sends what it says. Each room keeps a
 * {@link Diary} of what happened, and the three checks of version 3, section 11, are asked of it at every send.
 */
final class Household extends HouseholdDeck {

    private static final int STEPS = 60;

    private Household(long seed, Set<String> excused, StringBuilder log) {
        super(seed, excused, log);
    }

    /**
     * Lives one story.
     *
     * @return the first thing a check found wrong, or null
     */
    static String live(long seed, Set<String> excused, StringBuilder log) {
        return live(seed, excused, log, Aim.NONE);
    }

    static String live(long seed, Set<String> excused, StringBuilder log, Aim aim) {
        return lived(seed, excused, log, aim).wrong();
    }

    /** A story's first fault, or null, and what it did not ask check 4 of. */
    record Lived(String wrong, int plainOnOwn, int releases) {
    }

    static Lived lived(long seed, Set<String> excused, StringBuilder log, Aim aim) {
        Household household = new Household(seed, excused, log);
        household.aim = aim;
        household.play();
        return new Lived(household.wrong, household.plainOnOwn, household.releases);
    }

    // --- The story.

    private void play() {
        for (int number = 1; number <= 2; number++) {
            EveningRoom room = new EveningRoom(number, book);
            room.leader = number;
            rooms.put(number, room);
            diaries.put(number, new Diary(excused));
            room.address = one(List.of(Address.RADIO_RELAY, Address.RADIO_RELAY, Address.RADIO_DIRECT,
                Address.SECOND_RELAY, Address.ALBUM, Address.EMPTY));
            room.doing = room.address == Address.EMPTY ? STOPPED : PLAYING;
            room.listener = EveningRoom.relay(room.address);
            if (room.doing != STOPPED) {
                room.report(true, -HOUR);
                // It has sound as the story opens, though nothing has been said of it for an hour.
                room.lastAudio = room.listener ? 0 : room.lastAudio;
                room.seenPlaying = EveningRoom.direct(room.address) ? 0 : room.seenPlaying;
            }
        }
        Delays delays = new Delays(this);
        book.tellLate(delays::outside, delays::inside, this::arrived);
        takeSteps();
        advance(700);
        if (book.stale() != 0 && wrong == null) {
            wrong = "seed " + seed + ": " + book.stale() + " events told too late to be placed";
        }
    }

    private void takeSteps() {
        // As in life, a release is rare: at most one, in about one story in ten; its own run draws them thickly.
        int release = chance(Draw.RELEASE, 10) ? next(Draw.RELEASE, STEPS) : -1;
        for (int step = 0; step < STEPS && wrong == null; step++) {
            if (aim == Aim.RELEASE ? chance(Draw.RELEASE, 20) : step == release) {
                restart();
            } else {
                step();
            }
            pass();
        }
    }

    // --- The steps.

    @Override
    void meanwhile(EveningRoom room) {
        final Draw was = scene;
        scene = Draw.ANSWERS;
        if (chance(2)) {
            spell(room);
        } else {
            group(room);
        }
        scene = was;
    }

    private void step() {
        EveningRoom any = rooms.get(1 + next(2));
        EveningRoom room = rooms.get(any.leader);
        List<Runnable> steps = List.of(() -> favourite(room), () -> favourite(room), () -> album(room),
            () -> pause(room), () -> play(room), () -> toggle(room), () -> move(room), () -> appStop(room),
            () -> appStop(room), () -> appOther(room), () -> spell(room), () -> listener(room), this::station,
            () -> flags(room), () -> swap(room), () -> swap(room), () -> group(any),
            () -> speaker(room), () -> spell(room), () -> dies(room));
        one(steps).run();
    }

    /** A speaker dies with a call of ours out: the call fails and it is out of reach in the same seconds. */
    private void dies(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        Address target = one(RADIO);
        trace(room, "favourite " + target + " as the speaker dies");
        long press = pressLoad(room);
        ran(room, press, RoomEvent.Did.PLAYED);
        // It may have reached the speaker, so it was asked for (section 11): the call ends without an answer.
        diaries.get(room.number).asks(t, EveningRoom.key(target), target);
        long load = room.sent(RoomEvent.By.PRESS, target, EveningRoom.at(t), t);
        overUnseenPause(room);
        timedOut(room, target);
        lands(room, target);
        spell(room);
        advance(1 + next(5));
        room.answered(load, Restore.Delivery.UNSURE, false, t);
        advance(5 + next(120));
        if (!room.reachable) {
            spell(room);
        }
    }

    /** A person's act, told now, late, or never. */
    private void person(EveningRoom room, Diary.Kind kind) {
        Diary diary = diaries.get(room.number);
        boolean lost = chance(Draw.REPORTS, 3);
        String byRule = kind != Diary.Kind.STOP ? null : excused(room, diary);
        forced = chance(Draw.TELLING, 5) ? 1 + next(Draw.TELLING, 20) : 0;
        int by = forced;
        report(room, lost);
        forced = null;
        if (kind != Diary.Kind.START) {
            diary.wantsNothing();
        }
        trace(room, "the person: " + kind + (lost ? " (report lost)" : " told after " + by)
            + (byRule == null ? "" : " excused: " + byRule));
        String why = byRule == null ? null : "not someone's by section 3: " + byRule;
        if (lost) {
            diary.lost(kind, t, room.address, room.doing, why);
        } else {
            diary.acted(kind, t, t + by, room.address, room.doing, why);
        }
    }

    /** Why a stop now is nobody's by design, or null. */
    private String excused(EveningRoom room, Diary diary) {
        if (diary.readsAsALanding(t, room.address)) {
            return "it reads as that call landing";
        }
        return diary.excuseNow(room.address);
    }

    private void appStop(EveningRoom room) {
        if (!room.reachable || !moving(room)) {
            return;
        }
        boolean stop = chance(3) && room.doing == PLAYING;
        room.drop(Restore.Ended.BY_SPEAKER);
        room.doing = stop ? PAUSED : STOPPED;
        room.opening = false;
        person(room, stop ? Diary.Kind.PAUSE : Diary.Kind.STOP);
    }

    private void appOther(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        boolean quiet = !moving(room);
        room.drop(Restore.Ended.BY_SPEAKER);
        if (chance(2) || room.address == Address.EMPTY) {
            room.address = one(List.of(Address.RADIO_DIRECT, Address.SECOND_DIRECT, Address.ALBUM, Address.RADIO_RELAY,
                Address.SECOND_RELAY));
        }
        // A station that can't be opened is one the speaker never gets going.
        room.doing = stationAlive(room) || EveningRoom.relay(room.address) || room.address == Address.ALBUM ? PLAYING
            : STOPPED;
        room.opening = false;
        room.connect(stationAlive(room), t);
        Diary diary = diaries.get(room.number);
        // One the speaker never gets going is no start, and nothing is wanted of it.
        if (room.doing == STOPPED) {
            diary.wantsNothing();
            trace(room, "the person chose " + room.address + ", which does not open");
            room.report(stationAlive(room), t);
            return;
        }
        if (EveningRoom.radio(room.address)) {
            diary.allowed(t);
            diary.wants(t, EveningRoom.key(room.address));
        } else {
            diary.wantsNothing();
        }
        if (quiet) {
            person(room, Diary.Kind.START);
        } else {
            trace(room, "the person chose " + room.address);
            room.report(stationAlive(room), t);
        }
    }

    private void spell(EveningRoom room) {
        if (room.reachable) {
            trace(room, "out of reach");
            diaries.get(room.number).outOfReach("out of reach, nothing sounded since", t);
            room.offline(stationAlive(room), t);
            room.reachable = false;
            room.lingerUntil = t + one(List.of(5, 10, 40));
            return;
        }
        returns(room);
    }

    /** A speaker back from a spell, doing whatever it does. */
    private void returns(EveningRoom room) {
        Restore.Doing doing = one(List.of(STOPPED, STOPPED, PLAYING, TRANSITIONING, PAUSED));
        room.reachable = true;
        room.opening = false;
        if (doing == STOPPED && chance(3)) {
            room.address = Address.EMPTY;
        }
        // A speaker that holds nothing plays nothing; what was drawn is still drawn from, so that nothing reshuffles.
        boolean holds = room.address != Address.EMPTY;
        room.doing = holds ? doing : STOPPED;
        trace(room, "back " + doing + " " + room.address);
        settlesLater(room, doing, holds);
        if (doing == PAUSED && holds) {
            diaries.get(room.number).wantsNothing();
        }
        room.report(stationAlive(room), t);
        if (doing == PLAYING && chance(2) && holds) {
            room.connect(stationAlive(room), t);
        }
    }

    private void settlesLater(EveningRoom room, Restore.Doing doing, boolean holds) {
        if (doing == TRANSITIONING) {
            long due = t + 1 + next(60);
            if (holds) {
                settling.put(room, due);
            }
        }
    }

    private void listener(EveningRoom room) {
        if (!EveningRoom.relay(room.address) || !room.reachable) {
            return;
        }
        switch (next(4)) {
            case 0 -> {
                trace(room, "listener stuck");
                if (room.listener) {
                    drop(room, Restore.Ended.STUCK);
                    judge(room, Restore.Cause.LISTENER_LOST, t);
                }
            }
            case 1 -> {
                trace(room, "the speaker closes the connection");
                drop(room, Restore.Ended.BY_SPEAKER);
            }
            case 2 -> {
                room.cantReach = !room.cantReach;
                trace(room, "can't reach the relay: " + room.cantReach);
                if (room.cantReach) {
                    drop(room, Restore.Ended.STUCK);
                }
            }
            default -> {
                trace(room, "the speaker connects");
                if (moving(room)) {
                    room.connect(stationAlive(room), t);
                }
            }
        }
    }

    private void station() {
        if (chance(3)) {
            slow = one(List.of(3, 25, 60));
            return;
        }
        String key = one(List.of("radio", "second"));
        boolean dies = alive.get(key);
        alive.put(key, !dies);
        if (log != null) {
            log.append(t).append(" station ").append(key).append(dies ? " dies\n" : " recovers\n");
        }
        if (dies) {
            diedAt.put(key, t);
            leaders().stream().filter(room -> EveningRoom.key(room.address).equals(key))
                .forEach(room -> diaries.get(room.number).failed("our station failed"));
        }
    }

    private void flags(EveningRoom room) {
        switch (next(Draw.ANSWERS, 5)) {
            case 0 -> room.sendFails = true;
            case 1, 2 -> room.sendTimesOut = true;
            case 3 -> room.sendsTimeOutTaken = !room.sendsTimeOutTaken;
            default -> room.refuses = !room.refuses;
        }
        trace(room, "sends: fail " + room.sendFails + " time out " + room.sendTimesOut + " taken "
            + room.sendsTimeOutTaken + " refused " + room.refuses);
    }

    /** The quiet swap of version 3, section 7. */
    private void swap(EveningRoom room) {
        boolean quiet = room.facts().last() == RoomFacts.Last.SILENCE || !moving(room);
        // Section 7: a room that holds the relay's address, and no other.
        if (room.facts().owed() != null || !quiet || !EveningRoom.relay(room.address)) {
            return;
        }
        trace(room, "quiet swap");
        shell.swap(room);
        diaries.get(room.number).usedUp();
    }

    private void speaker(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        if (room.doing == PLAYING) {
            trace(room, "rebuffers");
            room.doing = TRANSITIONING;
            room.report(stationAlive(room), t);
            room.doing = PLAYING;
            room.report(stationAlive(room), t);
        }
    }

    private void group(EveningRoom any) {
        EveningRoom other = rooms.get(3 - any.number);
        if (rooms.get(1).leader == rooms.get(2).leader) {
            leave(any, other);
        } else {
            trace(any, "joins " + other.number);
            any.leader = other.number;
            any.lingerUntil = null;
            any.drop(Restore.Ended.BY_SPEAKER);
            any.tell(new RoomEvent.Joined(other.name()), t);
            diaries.get(any.number).copyOf(diaries.get(other.number));
            regroupedAt = t;
        }
    }

    /** One of a pair leaves; if it led, the other takes the music over. */
    private void leave(EveningRoom leaver, EveningRoom other) {
        boolean led = leaver.leader == leaver.number;
        Address address = one(List.of(Address.EMPTY, Address.ALBUM, Address.RADIO_RELAY, Address.RADIO_DIRECT));
        // As a speaker that leaves a group does, it is quiet: only someone can start it again.
        Restore.Doing doing = STOPPED;
        trace(leaver, "leaves, " + (led ? "having led" : "a member") + ", now " + address + " " + doing);
        regroupedAt = t;
        if (!led) {
            diaries.get(leaver.number).copyOf(diaries.get(other.number));
            diaries.get(leaver.number).wantsNothing();
            leaver.leader = leaver.number;
            leaver.address = address;
            leaver.doing = doing;
            leaver.opening = false;
            leaver.tell(new RoomEvent.Regrouped(true), t);
            other.tell(new RoomEvent.Regrouped(true), t);
            leaver.report(stationAlive(leaver), t);
            mayBeStarted(leaver);
            return;
        }
        boolean sounded = sounding(leaver);
        other.address = leaver.address;
        other.doing = leaver.doing;
        other.opening = leaver.opening;
        other.openFrom = leaver.openFrom;
        other.said = leaver.said;
        // The group's stream goes on to whoever leads it now.
        other.listener = leaver.listener;
        other.connectedAt = leaver.connectedAt;
        other.lastAudio = leaver.lastAudio;
        leaver.listener = false;
        other.leader = other.number;
        leaver.address = address;
        leaver.doing = doing;
        leaver.opening = false;
        boolean stays = EveningRoom.radio(address) && EveningRoom.radio(other.address);
        leaver.heir = other;
        // Music that sounds goes on with the stream. What is only owed stays where the debt does (section 4): with the
        // leader it belongs to, when a pair splits and both hold our address.
        if (!stays) {
            diaries.get(other.number).heirOf(diaries.get(leaver.number));
            diaries.get(leaver.number).wantsNothing();
        } else {
            diaries.get(other.number).copyOf(diaries.get(leaver.number));
            (sounded ? diaries.get(leaver.number) : diaries.get(other.number)).wantsNothing();
        }
        leaver.tell(new RoomEvent.Regrouped(stays), t);
        other.tell(new RoomEvent.Regrouped(true), t);
        if (leaver.facts().kept() != null) {
            other.tell(new RoomEvent.Inherit(leaver.name()), t);
        }
        leaver.report(stationAlive(leaver), t);
        other.report(stationAlive(other), t);
        // The debt is handed on at the next tick; after that the leaver leads its own music again.
        advance(2);
        if (leaver.leader == leaver.number && !leaver.facts().leads()) {
            leaver.tell(new RoomEvent.Regrouped(true), t);
        }
        mayBeStarted(leaver);
    }

    /** A step of its own: now and then someone starts the room that has just left. */
    private void mayBeStarted(EveningRoom leaver) {
        if (leaver.leader == leaver.number && chance(3)) {
            advance(1 + next(20));
            appOther(leaver);
        }
    }

    /** The service stops, cleanly or not, and a new run starts. */
    private void restart() {
        releases++;
        boolean clean = !chance(3);
        if (log != null) {
            log.append(t).append(clean ? " shutdown\n" : " the service is killed\n");
        }
        undelivered.clear();
        if (clean) {
            shell.close();
            shell.shutdown(leaders());
        }
        rooms.values().forEach(room -> room.listener = false);
        t += 5;
        book.forget();
        shell.restart();
        overtakeAll();
        for (EveningRoom room : leaders()) {
            startsAnew(room, clean);
            room.report(stationAlive(room), t, true);
            if (EveningRoom.relay(room.address) && moving(room) && room.reachable) {
                judge(room, Restore.Cause.LEFT_OVER, t);
            }
        }
    }

    /** What the diary still asks for once a new run has started. */
    private void startsAnew(EveningRoom room, boolean clean) {
        Diary diary = diaries.get(room.number);
        diary.cutOff("a new run", t);
        if (!clean) {
            diary.killed(moving(room));
        }
        if (room.reachable && moving(room)) {
            diary.allowed(t);
        } else if (!clean) {
            diary.excuseSilence("a debt open when a run was killed");
        } else if (!room.reachable || undelivered.contains(room)) {
            diary.excuseSilence("a debt that a shutdown could not deliver");
        }
    }
}
