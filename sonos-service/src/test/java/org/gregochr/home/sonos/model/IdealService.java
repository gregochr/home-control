package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.TransportState;

/**
 * A service that does exactly what the model's rules let it: whenever {@link Truth} says a room is owed music and may
 * be given it, it gives it, by the station's own address. When it looks, how long it waits and how often it tries are
 * version 3's section 2, the only timing it has.
 */
final class IdealService {

    /** A debt made "at once" is collected at the next look, within a second: the same second here. */
    static final int AT_ONCE = 0;
    private static final int TRIES = 5;
    private static final int[] BACK_OFF = {10, 20, 40, 80, 160, 200};
    /** A direct load, answered and still TRANSITIONING, is given at least this. */
    private static final int STILL_OPENING = 30;
    private static final int ASKED_AGAIN = 5;

    /** How a load of the service's own ends. */
    enum Delivery { DONE, NEVER_ARRIVED, TIMED_OUT, REFUSED }

    /** A room the service has reason to look at. */
    private static final class Watch {
        private int due;
        private int tries;
        /** When a load known to have failed is due again. */
        private int ifFailed = Integer.MAX_VALUE;
    }

    private final Stage stage;
    private final Map<Integer, Watch> watches = new HashMap<>();
    private final boolean givesWhenEither;
    /** What the evening does between a read and the send that may follow. */
    Runnable afterRead = () -> { };
    /** How the next load ends. */
    Delivery next = Delivery.DONE;
    boolean refuses;
    boolean stopped;
    int restores;
    /** What the model's judge said against a load it had itself allowed. */
    final List<String> judged = new ArrayList<>();

    IdealService(Stage stage, boolean givesWhenEither) {
        this.stage = stage;
        this.givesWhenEither = givesWhenEither;
    }

    /** Looks at the room in {@code seconds}, its tries as they are. */
    void look(int number, int seconds) {
        watches.computeIfAbsent(number, key -> new Watch()).due = stage.second + seconds;
    }

    /** A press, a move or a late landing: the debt is of a new age. */
    void lookAfresh(int number, int seconds) {
        watches.remove(number);
        look(number, seconds);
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
        }
    }

    void forget() {
        watches.clear();
    }

    void tick() {
        if (stopped) {
            return;
        }
        for (int number : new ArrayList<>(watches.keySet())) {
            Watch watch = watches.get(number);
            Speaker speaker = stage.speaker(number);
            if (watch == null || watch.due > stage.second || !speaker.reachable
                    || stage.household.groups.head(number) != speaker) {
                continue;
            }
            collect(speaker, watch);
        }
    }

    private void collect(Speaker speaker, Watch watch) {
        afterRead.run();
        if (Stage.ours(speaker.uri) && stage.sound(speaker.number) != org.gregochr.home.sonos.evening.Evening.Sound
                .SILENT) {
            stage.household.groups.of(speaker.number).forEach(stage.world.truth::playing);
            watches.remove(speaker.number);
        } else if (stage.sound(speaker.number) != org.gregochr.home.sonos.evening.Evening.Sound.SILENT
                || !may(speaker.number) || watch.tries >= TRIES) {
            watch.due = stage.second + ASKED_AGAIN;
        } else {
            send(speaker, watch);
        }
    }

    private boolean may(int number) {
        Truth truth = stage.world.truth;
        long now = stage.world.now();
        return truth.owed(number, now) || truth.mayUndo(number, now)
            || givesWhenEither && truth.mayGiveEither(number, now);
    }

    /** At a clean stop: what plays on the relay is handed back, and what is owed is given now. */
    void handBack() {
        stopped = true;
        for (Speaker speaker : stage.world.speakers) {
            if (stage.household.groups.head(speaker.number) != speaker || !speaker.reachable) {
                continue;
            }
            boolean playsOurs = speaker.onRelay() && speaker.moving()
                && stage.world.truth.startOfPlaying(stage.household.groups.of(speaker.number)).isEmpty();
            boolean owed = may(speaker.number) && stage.sound(speaker.number) == org.gregochr.home.sonos.evening
                .Evening.Sound.SILENT;
            if (playsOurs || owed) {
                send(speaker, new Watch());
            }
        }
    }

    private void send(Speaker speaker, Watch watch) {
        List<Integer> group = stage.household.groups.of(speaker.number);
        judged.addAll(speaker.moving() ? stage.world.truth.startOfPlaying(group)
            : stage.world.truth.startOfStopped(group, stage.world.now()));
        restores++;
        Delivery delivery = refuses ? Delivery.REFUSED : next;
        next = Delivery.DONE;
        if (delivery != Delivery.NEVER_ARRIVED) {
            watch.tries++;
            if (!stopped) {
                judged.addAll(stage.world.truth.tried(group));
            }
        }
        int wait = BACK_OFF[Math.min(Math.max(watch.tries - 1, 0), BACK_OFF.length - 1)];
        if (delivery == Delivery.DONE) {
            stage.take(speaker, Household.FAVOURITE_URI, TransportState.TRANSITIONING);
            stage.opening(speaker);
            stage.world.truth.restoreAnswered(group);
            wait = Math.max(wait, STILL_OPENING);
        }
        watch.ifFailed = stage.second + BACK_OFF[Math.min(Math.max(watch.tries - 1, 0), BACK_OFF.length - 1)];
        watch.due = stage.second + wait;
    }
}
