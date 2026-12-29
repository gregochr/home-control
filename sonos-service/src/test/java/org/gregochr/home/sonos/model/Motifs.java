package org.gregochr.home.sonos.model;

import static org.gregochr.home.sonos.model.Scenario.Kind.APP_GROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_STOP;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_SWITCH;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_UNGROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_FAVOURITE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_TOGGLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_AFTER;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_BEFORE;
import static org.gregochr.home.sonos.model.Scenario.Kind.HOLLOW;
import static org.gregochr.home.sonos.model.Scenario.Kind.LOSE_REPORTS;
import static org.gregochr.home.sonos.model.Scenario.Kind.RESTART;
import static org.gregochr.home.sonos.model.Scenario.Kind.SAYS_AGAIN;
import static org.gregochr.home.sonos.model.Scenario.Kind.SETTLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.STALL;
import static org.gregochr.home.sonos.model.Scenario.Kind.STATION_SILENT;
import static org.gregochr.home.sonos.model.Scenario.Kind.UNREACHABLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.VANISH;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * The orders that tilted seeds are drawn towards: a random run seldom puts several people's acts within seconds of
 * our own load, a silence or a refusal. Every gap and number is still drawn, so a motif is a neighbourhood and not a
 * story.
 */
final class Motifs {

    private final Random random;
    private final int rooms;
    private final List<Scenario.Event> events = new ArrayList<>();

    private Motifs(Random random, int rooms) {
        this.random = random;
        this.rooms = rooms;
    }

    static List<Scenario.Event> draw(Random random, int rooms) {
        Motifs motifs = new Motifs(random, rooms);
        motifs.one();
        return motifs.events;
    }

    /** The motifs, those that are drawn twice as often standing twice. */
    private void one() {
        List<Runnable> drawn = List.of(this::refusedPause, this::pauseOfAStoppedRoom, this::silentLoad,
            this::stopBeforeTheSend, this::aroundTheMove, this::coordinatorLeaves, this::stationSwitch,
            this::vanishing, this::oneStationTwoRooms, this::soundless, this::soundless, this::quietLoadThenApp,
            this::quietLoadThenApp, this::regroupThenTrouble, this::regroupThenTrouble, this::saidAgain,
            this::saidAgain, this::switchedWhileAway, this::switchedWhileAway);
        drawn.get(random.nextInt(drawn.size())).run();
    }

    private long soon() {
        long[] gaps = {0, 100, 300, 800, 2_000, 4_000, 6_000};
        return gaps[random.nextInt(gaps.length)];
    }

    private long moved() {
        long[] gaps = {10_000, 12_000, 14_000, 25_000, 40_000};
        return gaps[random.nextInt(gaps.length)];
    }

    private Scenario.Kind any(Scenario.Kind... kinds) {
        return kinds[random.nextInt(kinds.length)];
    }

    /** Half the time {@code kind} falls inside our next load instead. */
    private void add(long gap, Scenario.Kind kind, int room) {
        long when = random.nextBoolean() ? Scenario.insideALoad(random, kind, gap) : gap;
        events.add(new Scenario.Event(when, kind, room, random.nextInt(1000)));
    }

    private void refusedPause() {
        if (random.nextBoolean()) {
            add(moved(), APP_STOP, 1);
        }
        add(random.nextBoolean() ? soon() : moved(), any(UNREACHABLE, FAIL_BEFORE), 1);
        add(soon(), DECK_PAUSE, 1);
        add(random.nextBoolean() ? soon() : moved(), APP_PLAY, 1);
        add(random.nextBoolean() ? soon() : moved(), any(RESTART, RESTART, STATION_SILENT), 1);
    }

    private void pauseOfAStoppedRoom() {
        add(moved(), any(APP_STOP, APP_PAUSE), 1);
        add(soon(), DECK_PAUSE, 1);
        add(soon(), APP_PLAY, 1);
        add(moved(), any(STATION_SILENT, RESTART), 1);
    }

    private void silentLoad() {
        add(moved(), any(DECK_PAUSE, APP_PAUSE, APP_STOP), 1);
        add(soon(), any(RESTART, RESTART, STATION_SILENT), 1);
        add(random.nextBoolean() ? soon() : moved(), APP_PLAY, 1);
        add(moved(), any(STATION_SILENT, RESTART), 1);
    }

    private void stopBeforeTheSend() {
        add(moved(), STALL, 1);
        if (random.nextBoolean()) {
            add(soon(), any(DECK_FAVOURITE, DECK_PLAY, DECK_TOGGLE), 1);
        }
        add(soon(), any(APP_STOP, APP_PAUSE), 1);
        add(moved(), SETTLE, 1);
    }

    private void aroundTheMove() {
        add(moved(), any(APP_STOP, FAIL_AFTER, FAIL_BEFORE, LOSE_REPORTS, STALL, DECK_PAUSE, DECK_TOGGLE), 1);
        add(soon(), any(APP_STOP, APP_PLAY, DECK_PLAY, DECK_TOGGLE, STATION_SILENT, RESTART), 1);
        add(soon(), any(APP_PLAY, DECK_PLAY, DECK_PAUSE, SETTLE), 1);
    }

    private void coordinatorLeaves() {
        if (rooms < 2) {
            return;
        }
        add(soon(), APP_GROUP, 2);
        // Grouping a room with the first: the number picks the group it joins.
        events.set(events.size() - 1, new Scenario.Event(events.get(events.size() - 1).gap(), APP_GROUP, 2, 0));
        add(moved(), random.nextBoolean() ? DECK_FAVOURITE : SETTLE, 1);
        // Below 500 the group's coordinator is the one that leaves.
        events.add(new Scenario.Event(moved(), APP_UNGROUP, 1, random.nextInt(500)));
        add(soon(), any(RESTART, STATION_SILENT, DECK_PAUSE, SETTLE), 2);
        add(moved(), any(RESTART, STATION_SILENT, SETTLE), 2);
    }

    private void stationSwitch() {
        add(moved(), any(LOSE_REPORTS, STALL, SETTLE), 1);
        // The first station is radio_one: these numbers choose the other, then the first again.
        events.add(new Scenario.Event(soon(), DECK_FAVOURITE, 1, 1));
        if (random.nextBoolean()) {
            events.add(new Scenario.Event(soon(), DECK_FAVOURITE, 1, random.nextInt(2)));
        }
        add(random.nextBoolean() ? soon() : moved(), any(SETTLE, APP_STOP, DECK_TOGGLE, RESTART), 1);
    }

    private void vanishing() {
        add(moved(), any(VANISH, VANISH, UNREACHABLE), 1);
        add(soon(), any(SETTLE, DECK_PLAY, DECK_FAVOURITE, DECK_PAUSE), 1);
    }

    /**
     * A speaker that says it plays and does not: at the move (armed before it), at the way back, at the hand-back, at
     * a rejoin (while it plays), with reports lost and a press in between.
     */
    private void soundless() {
        if (random.nextInt(3) == 0) {
            add(soon(), LOSE_REPORTS, 1);
        }
        add(random.nextBoolean() ? soon() : moved(), any(HOLLOW, HOLLOW, FAIL_BEFORE, STATION_SILENT), 1);
        add(random.nextBoolean() ? soon() : moved(), any(HOLLOW, DECK_PAUSE, DECK_PLAY, DECK_TOGGLE, SETTLE), 1);
        add(soon(), any(HOLLOW, RESTART, APP_PLAY, DECK_PLAY, SETTLE), 1);
        add(moved(), any(SETTLE, RESTART, STATION_SILENT), 1);
    }

    /** A pause while a move is on its way, the quiet load after it failing or not, then the app and a restart. */
    private void quietLoadThenApp() {
        add(moved(), any(DECK_PAUSE, APP_PAUSE, APP_STOP), 1);
        if (random.nextInt(3) != 0) {
            add(soon(), FAIL_BEFORE, 1);
        }
        add(random.nextBoolean() ? soon() : moved(), APP_PLAY, 1);
        add(random.nextBoolean() ? soon() : moved(), any(RESTART, RESTART, STATION_SILENT), 1);
    }

    /** A group moved to the relay, its coordinator taken out, and trouble for the room that carries on. */
    private void regroupThenTrouble() {
        if (rooms < 2) {
            return;
        }
        events.add(new Scenario.Event(soon(), APP_GROUP, 2, 0));
        events.add(new Scenario.Event(soon(), DECK_FAVOURITE, 1, 0));
        events.add(new Scenario.Event(moved(), APP_UNGROUP, 1, random.nextInt(500)));
        add(random.nextBoolean() ? soon() : moved(), any(STATION_SILENT, STATION_SILENT, RESTART, DECK_PAUSE), 2);
        add(moved(), any(STATION_SILENT, RESTART, SETTLE), 2);
    }

    /** A play held up while the speaker says again what it plays, then a pause that does not take. */
    private void saidAgain() {
        add(moved(), STALL, 1);
        events.add(new Scenario.Event(soon(), any(DECK_FAVOURITE, DECK_PLAY), 1, random.nextInt(2)));
        events.add(new Scenario.Event(soon(), SAYS_AGAIN, 1, 0));
        add(random.nextBoolean() ? soon() : moved(), any(UNREACHABLE, FAIL_BEFORE), 1);
        add(soon(), DECK_PAUSE, 1);
        add(moved(), any(STATION_SILENT, RESTART, SETTLE), 1);
    }

    /**
     * Another source chosen in the app while nobody of the room is on the relay, or the speaker is out of reach, and
     * about when the next try of what is owed falls due.
     */
    private void switchedWhileAway() {
        long[] due = {0, 5_000, 9_000, 19_000, 29_000, 39_000, 79_000};
        add(moved(), any(HOLLOW, UNREACHABLE, STATION_SILENT, FAIL_BEFORE, VANISH), 1);
        if (random.nextInt(3) == 0) {
            add(soon(), LOSE_REPORTS, 1);
        }
        add(due[random.nextInt(due.length)], APP_SWITCH, 1);
        add(moved(), any(SETTLE, RESTART, STATION_SILENT, APP_STOP), 1);
    }

    private void oneStationTwoRooms() {
        if (rooms < 2) {
            return;
        }
        events.add(new Scenario.Event(soon(), DECK_FAVOURITE, 2, 0));
        add(moved(), any(STATION_SILENT, DECK_PAUSE, APP_STOP, RESTART), 1 + random.nextInt(2));
        add(soon(), any(STATION_SILENT, DECK_PLAY, APP_PLAY, RESTART), 1 + random.nextInt(2));
    }
}
