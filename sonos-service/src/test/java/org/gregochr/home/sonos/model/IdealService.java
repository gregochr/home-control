package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.evening.Evening.Sound;

/**
 * A service that does exactly what the model's rules let it: whenever {@link Truth} says a room is owed music and may
 * be given it, it gives it, by the station's own address. When it looks, how long it waits and how often it tries are
 * version 3's section 2, the only timing it has.
 */
final class IdealService {

    /** A debt made "at once" is collected at the next look, within a second: the same second here. */
    static final int AT_ONCE = 0;
    private static final int TRIES = 5;
    /** The waits after the first to the fifth restore. */
    private static final int[] BACK_OFF = {20, 40, 80, 160, 200};
    /** A direct load, answered and still TRANSITIONING, is given at least this. */
    private static final int STILL_OPENING = 30;
    private static final int ASKED_AGAIN = 5;
    /** Row 10: the waits for a speaker that does not answer. */
    private static final int[] NO_ANSWER = {5, 10, 20, 40, 60};
    /** Rows 8, 9 and 11. */
    private static final int SETTLING = 10;
    /** Row 15: asleep, asked again. */
    private static final int ASLEEP = 60;
    /** A relay load somebody is connected to is first due this long after it. */
    private static final int DUE_CONNECTED = 10;

    /** How a load of the service's own ends. */
    enum Delivery { DONE, NEVER_ARRIVED, TIMED_OUT, REFUSED }

    /** A room the service has reason to look at. */
    private static final class Watch {
        private int due;
        private int tries;
        /** When a load known to have failed is due again. */
        private int ifFailed = Integer.MAX_VALUE;
        /** The second of the press, move or landing whose first due this still is, or -1. */
        private int loadedAt = -1;
        private int unanswered;
        private int followsSince = -1;
    }

    /** A rule broken on purpose, to show that each of section 11's checks can fail. */
    enum Flaw {
        NONE,
        /** Dates a debt from the event that makes it, not from LAST ALIVE. */
        DATES_FROM_THE_EVENT,
        /** Never lets a debt expire. */
        NEVER_EXPIRES,
        /** Pays no attention to silence. */
        NO_SILENCE,
        /** Has no limit of tries. */
        NO_LIMIT,
        /** Never restores a station that failed. */
        FORGETS_FAILED
    }

    private final Stage stage;
    private final Map<Integer, Watch> watches = new HashMap<>();
    private final boolean givesWhenEither;
    private final Map<Integer, Integer> regroupedAt = new HashMap<>();
    private final Map<Integer, Integer> askedAt = new HashMap<>();
    private final Set<Integer> queued = new HashSet<>();
    /** What the evening does between a read and the send that may follow. */
    Runnable afterRead = () -> { };
    /** How the next load ends. */
    Delivery next = Delivery.DONE;
    boolean refuses;
    /** While the station is dead, a load with Play is answered and the speaker stands stopped, never seen opening. */
    boolean deadStands;
    /** Every load from now on times out, the speaker taking the address and standing stopped. */
    boolean takenUnanswered;
    boolean stopped;
    int restores;
    Watcher watcher = new Watcher() { };
    Flaw flaw = Flaw.NONE;
    /** What the model's judge said against a load it had itself allowed. */
    final List<String> judged = new ArrayList<>();

    IdealService(Stage stage, boolean givesWhenEither) {
        this.stage = stage;
        this.givesWhenEither = givesWhenEither;
    }

    /** Looks at the room in {@code seconds}, its tries as they are. */
    void look(int number, int seconds) {
        Watch watch = watches.computeIfAbsent(number, key -> new Watch());
        watch.due = stage.second + seconds;
        watch.loadedAt = -1;
    }

    /**
     * A load of ours that timed out lands. The open debt's own keeps its age and tries (section 2); any other makes a
     * new age.
     */
    void landed(int number, int seconds) {
        if (watches.containsKey(number) && stage.world.truth.holdsDebt(number)) {
            look(number, seconds);
            watches.get(number).loadedAt = stage.second;
        } else {
            lookAfresh(number, seconds);
        }
    }

    /** A room that joins takes over the group's record; its own ends. */
    void joined(int number) {
        watches.remove(number);
    }

    /** A press, a move or a late landing: the debt is of a new age. */
    void lookAfresh(int number, int seconds) {
        watches.remove(number);
        look(number, seconds);
        watches.get(number).loadedAt = stage.second;
    }

    /** Row 3: a command for the room is accepted and not run, or no longer. */
    void queued(int number, boolean waiting) {
        if (waiting) {
            queued.add(number);
        } else {
            queued.remove(number);
        }
    }

    /** Row 9: music is asked and nothing loaded by it. */
    void asked(int number) {
        askedAt.put(number, stage.second);
    }

    /** Row 8: the room's group changed. */
    void regrouped(List<Integer> rooms) {
        rooms.forEach(number -> regroupedAt.put(number, stage.second));
    }

    /** A report: one that changes what the rows answer is asked about at once. */
    void reported(int number) {
        Watch watch = watches.get(number);
        Speaker speaker = stage.speaker(number);
        boolean stoppedForGood = (speaker.state == TransportState.STOPPED || speaker.state == TransportState.PAUSED)
            && !may(number);
        if (watch != null && (!Stage.ours(speaker.uri) || stoppedForGood)) {
            watch.due = Math.min(watch.due, stage.second);
        }
    }

    /** A report says the speaker stopped: version 3, "known to have failed: the back-off only". */
    void reportedStopped(int number) {
        Watch watch = watches.get(number);
        if (watch != null) {
            watch.due = Math.min(watch.due, Math.max(stage.second, watch.ifFailed));
        }
    }

    void handOn(int from, int to) {
        Watch watch = watches.remove(from);
        if (watch != null) {
            watches.put(to, watch);
            stage.extra(to).direct = stage.extra(from).direct;
        }
        // Section 4: an heir's OUT_OF_REACH debt "waits for no first word of the OLD leader": within reach, it is due
        // 10 s after the hand-over; out of reach itself, it waits for its own first word.
        Room room = stage.world.truth.room(to);
        if (room.cause == Room.Cause.OUT_OF_REACH && stage.world.truth.holdsDebt(to) && stage.speaker(to).reachable) {
            look(to, SETTLING);
            watches.get(to).due = stage.second + SETTLING;
            watches.get(to).unanswered = 0;
        }
        regrouped(List.of(to));
    }

    void forget() {
        watches.clear();
        regroupedAt.clear();
        askedAt.clear();
        queued.clear();
    }

    void tick() {
        if (stopped) {
            return;
        }
        for (int number : new ArrayList<>(watches.keySet())) {
            Watch watch = watches.get(number);
            Speaker speaker = stage.speaker(number);
            if (watch != null && watch.due <= stage.second && stage.household.groups.head(number) == speaker) {
                collect(speaker, watch);
            }
        }
    }

    /** Section 6's rows for one room, in their order; those of silence are {@link Truth}'s. */
    private void collect(Speaker speaker, Watch watch) {
        int number = speaker.number;
        // The speaker is read first; what happens meanwhile is in what the rows are then asked with.
        if (speaker.reachable) {
            watcher.read(number);
            if (speaker.moving()) {
                stage.world.truth.knownMoving(stage.household.groups.of(number));
            }
            afterRead.run();
        }
        if (waits(speaker, watch) || leftByAddress(speaker, watch)) {
            return;
        }
        Truth truth = stage.world.truth;
        // Section 1, SOUND: "PLAYING" and audio; audio to a speaker still TRANSITIONING pays nothing.
        if (Stage.ours(speaker.uri) && !speaker.holdsReplaced() && speaker.state == TransportState.PLAYING
                && stage.sound(number) != Sound.SILENT) {
            stage.household.groups.of(number).forEach(truth::playing);
            watches.remove(number);
        } else if (!may(number)) {
            refused(speaker, watch);
        } else if (watch.tries >= TRIES && flaw != Flaw.NO_LIMIT) {
            // Row 23.
            leave(number, true);
        } else {
            send(speaker, watch);
        }
    }

    /** Rows 2, 3 and 8 to 10, and the later first due of a relay load somebody is connected to. */
    private boolean waits(Speaker speaker, Watch watch) {
        int number = speaker.number;
        Truth truth = stage.world.truth;
        if (truth.holdsDebt(number) && !Ledger.inWindow(truth.room(number), stage.world.now())
                && flaw != Flaw.NEVER_EXPIRES) {
            leave(number, true);
            return true;
        }
        int until = heldUntil(number);
        if (until <= stage.second && !speaker.reachable) {
            until = stage.second + NO_ANSWER[Math.min(watch.unanswered++, NO_ANSWER.length - 1)];
        }
        if (until <= stage.second && watch.loadedAt >= 0 && speaker.onRelay() && speaker.station != null) {
            until = watch.loadedAt + DUE_CONNECTED;
        }
        if (until > stage.second) {
            watch.due = until;
            return true;
        }
        watch.unanswered = 0;
        return false;
    }

    /** Rows 3, 8 and 9: the second they let the question be asked, at the earliest. */
    private int heldUntil(int number) {
        int until = stage.second;
        if (queued.contains(number)) {
            until = stage.second + 1;
        } else if (regroupedAt.containsKey(number)) {
            until = regroupedAt.get(number) + SETTLING;
        }
        return until <= stage.second && askedAt.containsKey(number) ? askedAt.get(number) + SETTLING : until;
    }

    /** Rows 11 to 18: what the speaker holds is not one of ours. */
    private boolean leftByAddress(Speaker speaker, Watch watch) {
        if (Stage.ours(speaker.uri)) {
            return false;
        }
        if (speaker.uri.startsWith("x-rincon:")) {
            follows(speaker, watch);
            return true;
        }
        boolean wasThere = speaker.holdsReplaced();
        boolean outOfReach = stage.world.truth.room(speaker.number).cause == Room.Cause.OUT_OF_REACH;
        // Row 14: an empty speaker that is moving was chosen so; rows 12 and 13 need it stopped or paused.
        if (!wasThere && !(speaker.uri.isEmpty() && outOfReach) || speaker.uri.isEmpty() && speaker.moving()) {
            leave(speaker.number, false);
            return true;
        }
        if (wasThere && speaker.moving()) {
            watch.due = stage.second + ASLEEP;
            return true;
        }
        return false;
    }

    /** Row 11. */
    private void follows(Speaker speaker, Watch watch) {
        watch.followsSince = watch.followsSince < 0 ? stage.second : watch.followsSince;
        watch.due = watch.followsSince + SETTLING;
        if (watch.due <= stage.second) {
            leave(speaker.number, false);
        }
    }

    /** Rows 6, 20 and 21: a stop or pause that is a person's ends the debt; silence not yet arrived only waits. */
    private void refused(Speaker speaker, Watch watch) {
        boolean stands = speaker.state == TransportState.STOPPED || speaker.state == TransportState.PAUSED;
        Truth truth = stage.world.truth;
        if (stands && truth.holdsDebt(speaker.number) && !truth.room(speaker.number).silenced) {
            leave(speaker.number, false);
        } else {
            watch.due = stage.second + ASKED_AGAIN;
        }
    }

    private void leave(int number, boolean resign) {
        stage.world.truth.ended(stage.household.groups.of(number), resign);
        watches.remove(number);
    }

    private boolean may(int number) {
        Truth truth = stage.world.truth;
        long now = stage.world.now();
        Room room = truth.room(number);
        boolean flawed = switch (flaw) {
            case NEVER_EXPIRES, NO_LIMIT -> truth.holdsDebt(number) && !room.silenced
                && truth.why(room) == Room.Why.OURS;
            case NO_SILENCE -> truth.holdsDebt(number) && room.silenced;
            default -> false;
        };
        if (flaw == Flaw.FORGETS_FAILED && room.cause == Room.Cause.STATION_FAILED) {
            return false;
        }
        return flawed || truth.owed(number, now) || truth.mayUndo(number, now)
            || givesWhenEither && truth.mayGiveEither(number, now);
    }

    /** At a clean stop: what plays on the relay is handed back, and what is owed is given now. */
    void handBack() {
        stopped = true;
        for (Speaker speaker : stage.world.speakers) {
            if (stage.household.groups.head(speaker.number) != speaker || !speaker.reachable) {
                continue;
            }
            // Section 2: HANDED_BACK makes a debt "only if LAST ALIVE is at most 10 min before".
            boolean playsOurs = speaker.onRelay() && speaker.moving()
                && Ledger.inWindow(stage.world.truth.room(speaker.number), stage.world.now())
                && stage.world.truth.startOfPlaying(stage.household.groups.of(speaker.number)).isEmpty();
            boolean owed = may(speaker.number) && stage.sound(speaker.number) == Sound.SILENT;
            if (playsOurs || owed) {
                send(speaker, new Watch());
            }
        }
    }

    private void send(Speaker speaker, Watch watch) {
        askedAt.remove(speaker.number);
        watch.loadedAt = -1;
        List<Integer> group = stage.household.groups.of(speaker.number);
        restores++;
        Delivery delivery = refuses ? Delivery.REFUSED : next;
        next = Delivery.DONE;
        watcher.restore(speaker.number, delivery, stopped);
        // Section 2: a send that never arrived is "as if never sent": it uses up no quickStop either.
        if (delivery != Delivery.NEVER_ARRIVED) {
            goesOut(speaker, group);
        }
        if (delivery != Delivery.NEVER_ARRIVED) {
            watch.tries++;
            if (!stopped) {
                judged.addAll(stage.world.truth.tried(group, stage.world.now()));
            }
        }
        int wait = BACK_OFF[Math.min(Math.max(watch.tries - 1, 0), BACK_OFF.length - 1)];
        if (delivery == Delivery.DONE && takenUnanswered) {
            takenUnanswered(speaker);
        } else if (delivery == Delivery.DONE) {
            answered(speaker, group);
            wait = Math.max(wait, STILL_OPENING);
        }
        watch.ifFailed = stage.second + BACK_OFF[Math.min(Math.max(watch.tries - 1, 0), BACK_OFF.length - 1)];
        watch.due = stage.second + wait;
    }

    /** What is asked of a load with Play as it goes out, and what the room it goes to loses by it. */
    private void goesOut(Speaker speaker, List<Integer> group) {
        Truth truth = stage.world.truth;
        boolean undoes = truth.mayUndo(speaker.number, stage.world.now());
        if (speaker.state == TransportState.STOPPED) {
            truth.stoodStopped(group);
        }
        judged.addAll(speaker.moving() ? truth.startOfPlaying(group)
            : truth.startOfStopped(group, stage.world.now()));
        if (undoes) {
            truth.stopUndone(group);
        }
    }

    /** A load the speaker took and never answered: the address is there, stopped, and replaced what was. */
    private void takenUnanswered(Speaker speaker) {
        String was = speaker.uri;
        stage.take(speaker, stage.extra(speaker.number).direct, TransportState.STOPPED);
        speaker.replacedByUs = true;
        speaker.replaced = was;
    }

    private void answered(Speaker speaker, List<Integer> group) {
        boolean stands = deadStands && !stage.stationAlive;
        stage.take(speaker, stage.extra(speaker.number).direct,
            stands ? TransportState.STOPPED : TransportState.TRANSITIONING);
        if (!stands) {
            stage.opening(speaker);
        }
        stage.world.truth.restoreAnswered(group);
    }
}
