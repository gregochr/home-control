package org.gregochr.home.sonos.command;

import java.util.Set;
import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;


import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * A random evening, or several, in two rooms with two stations: speakers that stop, drop off and come back, reports
 * that are lost or told late, calls that time out and land, quiet swaps, regroupings, hours in which nothing happens.
 * The service is an {@link EveningShell}, which asks {@link Restore#decide} and sends what it says. Each room keeps a
 * {@link Diary} of what happened, and the three checks of version 3, section 11, are asked of it at every send.
 */
final class Household extends HouseholdDeck {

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
            room.address = one(Weights.START);
            room.doing = room.address == Address.EMPTY ? STOPPED : PLAYING;
            room.listener = EveningRoom.relay(room.address);
            if (room.doing != STOPPED) {
                room.report(true, -HOUR);
                // It has sound as the story opens, though nothing has been said of it for an hour.
                room.lastAudio = room.listener ? 0 : room.lastAudio;
                room.seenPlaying = EveningRoom.direct(room.address) ? 0 : room.seenPlaying;
            }
        }
        book.tellLate(event -> Weights.outside(this, event), event -> Weights.inside(this, event), this::arrived);
        takeSteps();
        advance(700);
        if (book.stale() != 0 && wrong == null) {
            wrong = "seed " + seed + ": " + book.stale() + " events told too late to be placed";
        }
    }

    private void takeSteps() {
        // As in life, a release is rare: at most one, in about one story in ten; its own run draws them thickly.
        int release = chance(Draw.RELEASE, Weights.STORY_WITH_A_RELEASE) ? next(Draw.RELEASE, Weights.STEPS) : -1;
        for (int step = 0; step < Weights.STEPS && wrong == null; step++) {
            if (aim == Aim.RELEASE ? chance(Draw.RELEASE, Weights.STEP_THAT_IS_A_RELEASE) : step == release) {
                restart();
            } else {
                step();
            }
            Weights.pass(this);
        }
    }

    // --- The steps.

    @Override
    void meanwhile(EveningRoom room) {
        final Draw was = scene;
        scene = Draw.ANSWERS;
        if (chance(Weights.A_SPELL_RATHER_THAN_A_GROUP)) {
            spell(room);
        } else {
            group(room);
        }
        scene = was;
    }

    private void step() {
        EveningRoom any = rooms.get(1 + next(Weights.EITHER_ROOM));
        EveningRoom room = rooms.get(any.leader);
        one(Weights.steps(this, room, any)).run();
    }

    /** A speaker dies with a call of ours out: the call fails and it is out of reach in the same seconds. */
    void dies(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        Address target = one(Weights.RADIO);
        trace(room, "favourite " + target + " as the speaker dies");
        long press = pressLoad(room);
        ran(room, press, RoomEvent.Did.PLAYED);
        // It may have reached the speaker, so it was asked for (section 11): the call ends without an answer.
        diaries.get(room.number).asks(t, EveningRoom.key(target), target);
        long load = room.sent(RoomEvent.By.PRESS, target, EveningRoom.at(t), t);
        overUnseenPause(room);
        lands(room, target);
        spell(room);
        advance(draw(Weights.DIES_WITH_THE_CALL_OUT_AFTER));
        room.answered(load, Restore.Delivery.UNSURE, false, t);
        advance(draw(Weights.DIES_AND_STAYS_AWAY));
        if (!room.reachable) {
            spell(room);
        }
    }

    /** A person's act, told now, late, or never. */
    private void person(EveningRoom room, Diary.Kind kind) {
        Diary diary = diaries.get(room.number);
        boolean lost = chance(Draw.REPORTS, Weights.ACT_REPORT_LOST);
        String byRule = kind != Diary.Kind.STOP ? null : diary.excuseNow(room.address);
        forced = chance(Draw.TELLING, Weights.ACT_REPORT_LATE) ? draw(Draw.TELLING, Weights.ACT_LATE_BY) : 0;
        int by = forced;
        if (kind != Diary.Kind.START) {
            diary.wantsNothing();
        }
        trace(room, "the person: " + kind + (lost ? " (report lost)" : " told after " + by)
            + (byRule == null ? "" : " excused: " + byRule));
        String why = Excuses.notSomeones(byRule);
        // Sent once the diary has it: thrown away for a gap, this act is taken back, and the read tells of it.
        if (lost) {
            diary.lost(kind, t, room.address, room.doing, why);
        } else {
            Act act = diary.acted(kind, t, t + by, room.address, room.doing, why);
            book.whenThrown(() -> diary.notTold(act));
        }
        report(room, lost);
        forced = null;
    }

    void appStop(EveningRoom room) {
        if (!room.reachable || !moving(room)) {
            return;
        }
        boolean stop = chance(Weights.PAUSE_IN_THE_APP) && room.doing == PLAYING;
        room.drop(Restore.Ended.BY_SPEAKER);
        room.doing = stop ? PAUSED : STOPPED;
        room.opening = false;
        person(room, stop ? Diary.Kind.PAUSE : Diary.Kind.STOP);
    }

    void appOther(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        boolean quiet = !moving(room);
        room.drop(Restore.Ended.BY_SPEAKER);
        if (chance(Weights.APP_CHOOSES_ANEW) || room.address == Address.EMPTY) {
            room.address = one(Weights.APP_CHOICES);
        }
        // A station that can't be opened is one the speaker never gets going.
        room.doing = stationAlive(room) || EveningRoom.relay(room.address) || room.address == Address.ALBUM ? PLAYING
            : STOPPED;
        room.opening = false;
        room.connect(stationAlive(room), t);
        Diary diary = diaries.get(room.number);
        // One the speaker never gets going is no start, and nothing is wanted of it.
        if (room.doing == STOPPED) {
            diary.wantsNothing(Excuses.CHOSE_WHAT_DOES_NOT_OPEN, t);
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

    void spell(EveningRoom room) {
        if (room.reachable) {
            trace(room, "out of reach");
            diaries.get(room.number).outOfReach(Excuses.SPELL, t);
            book.lostOnTheWay(room.name());
            room.offline(stationAlive(room), t);
            room.reachable = false;
            room.lingerUntil = t + one(Weights.LINGERS);
            return;
        }
        returns(room);
    }

    /** A speaker back from a spell, doing whatever it does. */
    private void returns(EveningRoom room) {
        Restore.Doing doing = one(Weights.BACK_DOING);
        room.reachable = true;
        room.opening = false;
        boolean stoodQuiet = !moving(room);
        if (doing == STOPPED && chance(Weights.BACK_HOLDING_NOTHING)) {
            room.address = Address.EMPTY;
        }
        // A speaker that holds nothing plays nothing; what was drawn is still drawn from, so that nothing reshuffles.
        boolean holds = room.address != Address.EMPTY;
        room.doing = backAs(room, doing, holds);
        if (stoodQuiet && room.doing == PLAYING && EveningRoom.radio(room.address)) {
            startedWhileAway(room);
        }
        trace(room, "back " + doing + " " + room.address);
        settlesLater(room, doing, holds);
        if (doing == PAUSED && holds) {
            diaries.get(room.number).wantsNothing(Excuses.BACK_PAUSED, t);
        }
        room.report(stationAlive(room), t);
        book.voidedByWord(room.name());
        if (doing == PLAYING && chance(Weights.BACK_AND_CONNECTS) && holds) {
            room.connect(stationAlive(room), t);
        }
    }

    /**
     * What it is doing as it comes back. A speaker can't come back playing a station that has been dead for longer
     * than its buffer (docs/STEP-11.md, "About 19 seconds" of buffer): it is still asking for it.
     */
    private Restore.Doing backAs(EveningRoom room, Restore.Doing drawn, boolean holds) {
        boolean starved = holds && drawn == PLAYING && EveningRoom.direct(room.address) && !stationAlive(room)
            && t - diedAt.get(EveningRoom.key(room.address)) >= EveningRoom.BUFFER;
        return starved ? TRANSITIONING : holds ? drawn : STOPPED;
    }

    /**
     * A room that stood quiet is back playing our radio, and the newest thing done at it that is known of is a
     * person's stop or pause, later than the last press: it was started while it was away, and the first word after a
     * spell is then a start in the app (version 3, section 3).
     */
    private void startedWhileAway(EveningRoom room) {
        Diary diary = diaries.get(room.number);
        Act last = diary.latest(t);
        if (last == null || last.kind == Diary.Kind.START || last.undone
                || diary.press != null && last.at <= diary.press.since) {
            return;
        }
        diary.allowed(t);
        diary.acted(Diary.Kind.START, t, t, room.address, PLAYING, null);
        diary.wants(t, EveningRoom.key(room.address));
    }

    private void settlesLater(EveningRoom room, Restore.Doing doing, boolean holds) {
        if (doing == TRANSITIONING) {
            long due = t + draw(Weights.BACK_STILL_OPENING_FOR);
            if (holds) {
                settling.put(room, due);
            }
        }
    }

    void listener(EveningRoom room) {
        if (!EveningRoom.relay(room.address) || !room.reachable) {
            return;
        }
        switch (next(Weights.LISTENER_EVENTS)) {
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

    void station() {
        if (chance(Weights.STATION_GETS_SLOW)) {
            slow = one(Weights.OPENING_TIMES);
            return;
        }
        String key = one(Weights.STATIONS);
        boolean dies = alive.get(key);
        alive.put(key, !dies);
        if (log != null) {
            log.append(t).append(" station ").append(key).append(dies ? " dies\n" : " recovers\n");
        }
        if (dies) {
            diedAt.put(key, t);
            leaders().stream().filter(room -> EveningRoom.key(room.address).equals(key))
                .forEach(room -> diaries.get(room.number).failed(Excuses.OUR_STATION_FAILED));
        }
    }

    void flags(EveningRoom room) {
        Weights.flags(this, room);
        trace(room, "sends: fail " + room.sendFails + " time out " + room.sendTimesOut + " taken "
            + room.sendsTimeOutTaken + " refused " + room.refuses);
    }

    /** The quiet swap of version 3, section 7, the speaker read under the lock as its last step (ReloadRunner). */
    void swap(EveningRoom room) {
        boolean quiet = room.facts().last() == RoomFacts.Last.SILENCE || !moving(room);
        // Section 7: a room that holds the relay's address, and no other.
        if (room.facts().owed() != null || !quiet || !EveningRoom.relay(room.address)) {
            return;
        }
        Restore.Observation is = shell.newRead(room);
        boolean moves = is.doing() == PLAYING || is.doing() == TRANSITIONING;
        // No swap if the read isn't answered, the address is no relay's, a debt is open, or it moves unsilenced.
        if (is.address() == null || is.doing() == null || room.facts().owed() != null || !is.anyRelay()
                || moves && room.facts().last() != RoomFacts.Last.SILENCE) {
            return;
        }
        trace(room, "quiet swap");
        shell.swap(room);
    }

    void speaker(EveningRoom room) {
        if (!room.reachable) {
            return;
        }
        if (room.doing == TRANSITIONING && EveningRoom.relay(room.address)) {
            // On the relay's address this is no excuse: there the relay knows that the station ended (section 13).
            trace(room, "the speaker gives up");
            room.drop(Restore.Ended.BY_SPEAKER);
            room.doing = STOPPED;
            room.opening = false;
            room.report(stationAlive(room), t);
        } else if (room.doing == PLAYING) {
            trace(room, "rebuffers");
            room.doing = TRANSITIONING;
            room.report(stationAlive(room), t);
            room.doing = PLAYING;
            room.report(stationAlive(room), t);
        }
    }

    void group(EveningRoom any) {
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
        Address address = one(Weights.LEAVER_SHOWS);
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
        if (leaver.leader == leaver.number && chance(Weights.LEAVER_IS_STARTED)) {
            advance(draw(Weights.STARTED_AFTER));
            appOther(leaver);
        }
    }

    /** The service stops, cleanly or not, and a new run starts. */
    private void restart() {
        releases++;
        boolean clean = !chance(Weights.RELEASE_THAT_KILLS);
        if (log != null) {
            log.append(t).append(clean ? " shutdown\n" : " the service is killed\n");
        }
        undelivered.clear();
        if (clean) {
            shell.close();
            shell.shutdown(leaders());
        }
        rooms.values().forEach(EveningRoom::processEnds);
        judgedDeath.clear();
        t += 5;
        book.forget();
        forgetChecks();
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
        diary.cutOff(Excuses.NEW_RUN, t);
        if (!clean) {
            diary.killed(moving(room));
        }
        if (room.reachable && moving(room)) {
            diary.allowed(t);
            return;
        }
        String why = Excuses.newRun(clean, room.reachable, undelivered, room);
        if (why != null) {
            diary.excuseSilence(why);
        }
    }
}
