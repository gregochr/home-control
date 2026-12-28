package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

/** A seed's events: what people and the household do, and when. Shrinking leaves events out of the list. */
record Scenario(long seed, int rooms, List<Scenario.Event> events) {

    enum Kind {
        DECK_FAVOURITE, DECK_PLAY, DECK_PAUSE, DECK_TOGGLE, DECK_NEXT,
        APP_PLAY, APP_STOP, APP_PAUSE, APP_GROUP, APP_UNGROUP,
        UNREACHABLE, VANISH, STATION_SILENT, FAIL_BEFORE, FAIL_AFTER, STALL,
        LOSE_REPORTS, RESTART, CRASH, WALL_STEP, SETTLE
    }

    /** One event, {@code gap} milliseconds after the one before it, on a room, with a number it may use. */
    record Event(long gap, Kind kind, int room, int value) {

        @Override
        public String toString() {
            return "+" + gap + "ms " + kind + " room " + room + " (" + value + ")";
        }
    }

    private static final long[] GAPS = {0, 100, 300, 800, 2_000, 4_000, 6_000, 12_000, 25_000, 40_000, 90_000,
        400_000, 700_000};
    private static final Kind[] WEIGHTED = weighted();

    private static Kind[] weighted() {
        List<Kind> kinds = new ArrayList<>();
        add(kinds, 6, Kind.DECK_FAVOURITE, Kind.DECK_PAUSE, Kind.APP_STOP);
        add(kinds, 4, Kind.DECK_PLAY, Kind.DECK_TOGGLE, Kind.APP_PLAY);
        add(kinds, 2, Kind.APP_PAUSE, Kind.APP_GROUP, Kind.APP_UNGROUP, Kind.UNREACHABLE, Kind.FAIL_BEFORE,
            Kind.FAIL_AFTER, Kind.STALL, Kind.LOSE_REPORTS, Kind.RESTART, Kind.VANISH, Kind.STATION_SILENT);
        add(kinds, 3, Kind.SETTLE);
        add(kinds, 1, Kind.DECK_NEXT, Kind.CRASH, Kind.WALL_STEP);
        return kinds.toArray(Kind[]::new);
    }

    private static void add(List<Kind> to, int times, Kind... kinds) {
        for (Kind kind : kinds) {
            for (int i = 0; i < times; i++) {
                to.add(kind);
            }
        }
    }

    static Scenario of(long seed) {
        Random random = new Random(seed * 0x9E3779B97F4A7C15L);
        int rooms = 1 + random.nextInt(3);
        List<Event> events = new ArrayList<>();
        // Something plays first, so that there is a room to move.
        events.add(new Event(0, Kind.DECK_FAVOURITE, 1, 0));
        int count = 2 + random.nextInt(14);
        for (int i = 0; i < count; i++) {
            long gap = GAPS[random.nextInt(random.nextInt(8) == 0 ? GAPS.length : GAPS.length - 2)];
            events.add(new Event(gap, WEIGHTED[random.nextInt(WEIGHTED.length)], 1 + random.nextInt(rooms),
                random.nextInt(1000)));
        }
        return new Scenario(seed, rooms, List.copyOf(events));
    }

    Scenario with(List<Event> fewer) {
        return new Scenario(seed, rooms, List.copyOf(fewer));
    }

    String describe() {
        return "seed " + seed + ", " + rooms + " room(s)\n  "
            + events.stream().map(Event::toString).collect(Collectors.joining("\n  "));
    }
}
