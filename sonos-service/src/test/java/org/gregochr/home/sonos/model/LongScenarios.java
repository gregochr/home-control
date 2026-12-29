package org.gregochr.home.sonos.model;

import static org.gregochr.home.sonos.model.Scenario.Kind.APP_GROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_STOP;
import static org.gregochr.home.sonos.model.Scenario.Kind.APP_UNGROUP;
import static org.gregochr.home.sonos.model.Scenario.Kind.CRASH;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_FAVOURITE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PAUSE;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_PLAY;
import static org.gregochr.home.sonos.model.Scenario.Kind.DECK_TOGGLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_AFTER;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_BEFORE;
import static org.gregochr.home.sonos.model.Scenario.Kind.FAIL_LATE;
import static org.gregochr.home.sonos.model.Scenario.Kind.HOLLOW;
import static org.gregochr.home.sonos.model.Scenario.Kind.LOSE_REPORTS;
import static org.gregochr.home.sonos.model.Scenario.Kind.RESTART;
import static org.gregochr.home.sonos.model.Scenario.Kind.SAYS_AGAIN;
import static org.gregochr.home.sonos.model.Scenario.Kind.SETTLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.STATION_SILENT;
import static org.gregochr.home.sonos.model.Scenario.Kind.STATION_STALE;
import static org.gregochr.home.sonos.model.Scenario.Kind.UNREACHABLE;
import static org.gregochr.home.sonos.model.Scenario.Kind.VANISH;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Every eighth seed: neighbourhoods an even run all but never reaches. A quiet swap and then a start in the app, a load
 * that timed out and lands later (over a newer station too), hours of quiet, a lost stop report, and the orders that
 * led to faults we have had. The other seeds are drawn as before, so that what finds a fault goes on finding it.
 */
final class LongScenarios {

    private final Random random;
    private final List<Scenario.Event> events = new ArrayList<>();

    private LongScenarios(Random random) {
        this.random = random;
    }

    static Scenario of(long seed) {
        LongScenarios drawn = new LongScenarios(new Random(seed * 0x9E3779B97F4A7C15L + 1));
        drawn.favourite(0, 0);
        List<Runnable> families = List.of(drawn::swapThenApp, drawn::swapThenApp, drawn::lateLanding,
            drawn::lateLanding, drawn::hoursQuiet, drawn::refusedPause, drawn::pauseThatTook,
            drawn::coordinatorTroubled, drawn::ourLoadAndTheApp, drawn::oldStation);
        families.get(drawn.random.nextInt(families.size())).run();
        return new Scenario(seed, 2, List.copyOf(drawn.events));
    }

    private void add(long gap, Scenario.Kind kind, int room) {
        events.add(new Scenario.Event(gap, kind, room, random.nextInt(1000)));
    }

    private void maybe(long gap, Scenario.Kind kind, int room) {
        if (random.nextBoolean()) {
            add(gap, kind, room);
        }
    }

    /** A favourite from the deck: the number picks the station. */
    private void favourite(long gap, int station) {
        events.add(new Scenario.Event(gap, DECK_FAVOURITE, 1, station));
    }

    private long pick(long... gaps) {
        return gaps[random.nextInt(gaps.length)];
    }

    private long soon() {
        return pick(0, 100, 300, 800, 2_000, 4_000, 6_000);
    }

    private long moved() {
        return pick(10_000, 12_000, 14_000, 25_000, 40_000);
    }

    private long inside() {
        return Scenario.insideALoad(random, DECK_PAUSE, 0);
    }

    private Scenario.Kind any(Scenario.Kind... kinds) {
        return kinds[random.nextInt(kinds.length)];
    }

    private void swapThenApp() {
        add(moved(), any(DECK_PAUSE, APP_PAUSE, APP_STOP), 1);
        add(moved(), any(STATION_STALE, STATION_STALE, RESTART, CRASH), 1);
        add(pick(2_000, 4_000, 12_000, 25_000, 40_000, 90_000), APP_PLAY, 1);
        add(moved(), any(APP_STOP, APP_PAUSE, STATION_SILENT, HOLLOW, UNREACHABLE, RESTART), 1);
        maybe(moved(), any(STATION_SILENT, UNREACHABLE, RESTART, SETTLE), 1);
    }

    /** A press that times out and is carried out later, perhaps after the other station has taken its place. */
    private void lateLanding() {
        add(moved(), FAIL_LATE, 1);
        favourite(soon(), 0);
        if (random.nextBoolean()) {
            favourite(moved(), 1);
        }
        maybe(moved(), any(DECK_PAUSE, APP_STOP), 1);
        add(pick(40_000, 90_000, 400_000, 700_000, 3_600_000), any(STATION_STALE, RESTART, SETTLE, APP_PLAY), 1);
        maybe(moved(), any(APP_STOP, STATION_SILENT, UNREACHABLE, RESTART), 1);
    }

    private void hoursQuiet() {
        maybe(moved(), FAIL_AFTER, 1);
        maybe(soon(), LOSE_REPORTS, 1);
        add(moved(), any(DECK_PAUSE, APP_PAUSE, APP_STOP), 1);
        add(pick(3_600_000, 7_200_000), any(RESTART, STATION_STALE, UNREACHABLE, DECK_PLAY, APP_PLAY), 1);
        maybe(moved(), any(APP_STOP, STATION_SILENT, UNREACHABLE, RESTART), 1);
    }

    private void refusedPause() {
        if (random.nextBoolean()) {
            add(pick(90_000, 40_000), CRASH, 1);
            favourite(300, 0);
        }
        maybe(300, SAYS_AGAIN, 1);
        add(random.nextBoolean() ? inside() : pick(800, 6_000, 12_000), any(FAIL_BEFORE, FAIL_BEFORE, UNREACHABLE), 1);
        add(random.nextBoolean() ? inside() : soon(), any(DECK_PAUSE, DECK_PAUSE, DECK_TOGGLE), 1);
        maybe(moved(), any(SETTLE, STATION_SILENT), 1);
    }

    private void pauseThatTook() {
        if (random.nextBoolean()) {
            add(moved(), VANISH, 1);
            add(soon(), DECK_PAUSE, 1);
        } else {
            add(soon(), DECK_PAUSE, 1);
            add(moved(), APP_PLAY, 1);
            add(moved(), any(VANISH, UNREACHABLE, STATION_SILENT), 1);
        }
        maybe(moved(), any(SETTLE, RESTART), 1);
    }

    /** Two rooms in a group, and trouble about when the group is broken up again. */
    private void coordinatorTroubled() {
        events.add(new Scenario.Event(moved(), APP_GROUP, 2, 0));
        maybe(moved(), DECK_FAVOURITE, 1);
        maybe(moved(), any(UNREACHABLE, FAIL_BEFORE, STATION_SILENT), 1);
        add(pick(100, 2_000, 12_000), APP_UNGROUP, 1);
        maybe(soon(), UNREACHABLE, 2);
        maybe(moved(), any(SETTLE, RESTART, STATION_SILENT), 2);
    }

    private void ourLoadAndTheApp() {
        if (random.nextBoolean()) {
            add(inside(), APP_PLAY, 1);
            favourite(300, 0);
        } else {
            add(moved(), FAIL_AFTER, 2);
            add(moved(), FAIL_AFTER, 1);
            add(soon(), DECK_PLAY, 1);
            add(inside(), FAIL_BEFORE, 1);
            add(soon(), HOLLOW, 1);
        }
        maybe(moved(), any(SETTLE, STATION_SILENT, RESTART), 1);
    }

    private void oldStation() {
        add(soon(), LOSE_REPORTS, 1);
        maybe(moved(), DECK_FAVOURITE, 1);
        add(inside(), FAIL_BEFORE, 1);
        add(moved(), DECK_PAUSE, 1);
        add(soon(), APP_PLAY, 1);
        add(moved(), any(RESTART, STATION_SILENT), 1);
    }
}
