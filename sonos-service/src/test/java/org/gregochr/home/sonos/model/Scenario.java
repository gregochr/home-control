package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.stream.Collectors;

/**
 * A seed's events: what people and the household do, and when. Shrinking leaves events out of the list. One seed in
 * three is drawn evenly; the others have one or two of {@link Motifs} laid into an even run.
 *
 * <p>Left out: ramps and fades (so a fade's final pause too), stereo pairs and bonded players, and commands of
 * different rooms running truly in parallel. There is no deck stop: the service has no such command.
 */
record Scenario(long seed, int rooms, List<Scenario.Event> events) {

    enum Kind {
        DECK_FAVOURITE, DECK_PLAY, DECK_PAUSE, DECK_TOGGLE, DECK_NEXT, DECK_PREVIOUS, DECK_ITEM, DECK_STREAM,
        DECK_GROUP, DECK_UNGROUP, DECK_GROUP_TOGGLE,
        APP_PLAY, APP_STOP, APP_PAUSE, APP_GROUP, APP_UNGROUP, APP_SWITCH,
        UNREACHABLE, VANISH, STATION_SILENT, FAIL_BEFORE, FAIL_AFTER, STALL,
        LOSE_REPORTS, RESTART, CRASH, WALL_STEP, SETTLE, HOLLOW, SAYS_AGAIN, STATION_STALE, FAIL_LATE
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
        add(kinds, 4, Kind.DECK_PLAY, Kind.DECK_TOGGLE, Kind.APP_PLAY, Kind.APP_SWITCH);
        add(kinds, 2, Kind.APP_PAUSE, Kind.APP_GROUP, Kind.APP_UNGROUP, Kind.UNREACHABLE, Kind.FAIL_BEFORE,
            Kind.FAIL_AFTER, Kind.STALL, Kind.LOSE_REPORTS, Kind.RESTART, Kind.VANISH, Kind.STATION_SILENT);
        add(kinds, 3, Kind.SETTLE, Kind.HOLLOW, Kind.SAYS_AGAIN);
        add(kinds, 1, Kind.DECK_NEXT, Kind.DECK_PREVIOUS, Kind.DECK_ITEM, Kind.DECK_STREAM, Kind.DECK_GROUP,
            Kind.DECK_UNGROUP, Kind.DECK_GROUP_TOGGLE, Kind.CRASH, Kind.WALL_STEP);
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
        if (seed % 8 == 5) {
            return LongScenarios.of(seed);
        }
        Random random = new Random(seed * 0x9E3779B97F4A7C15L);
        boolean tilted = seed % 3 != 0;
        int rooms = 1 + random.nextInt(3);
        if (tilted) {
            rooms = Math.max(rooms, random.nextInt(3) == 0 ? 1 : 2);
        }
        List<Event> events = new ArrayList<>();
        // Something plays first, so that there is a room to move.
        events.add(new Event(0, Kind.DECK_FAVOURITE, 1, 0));
        even(events, random, rooms, tilted ? random.nextInt(3) : 2 + random.nextInt(14));
        if (tilted) {
            events.addAll(Motifs.draw(random, rooms));
            even(events, random, rooms, random.nextInt(3));
            if (random.nextInt(3) == 0) {
                events.addAll(Motifs.draw(random, rooms));
            }
        }
        return new Scenario(seed, rooms, List.copyOf(events));
    }

    private static void even(List<Event> events, Random random, int rooms, int count) {
        for (int i = 0; i < count; i++) {
            long gap = GAPS[random.nextInt(random.nextInt(8) == 0 ? GAPS.length : GAPS.length - 2)];
            Kind kind = WEIGHTED[random.nextInt(WEIGHTED.length)];
            if (random.nextInt(5) == 0) {
                gap = insideALoad(random, kind, gap);
            }
            events.add(new Event(gap, kind, 1 + random.nextInt(rooms), random.nextInt(1000)));
        }
    }

    /**
     * A gap that puts {@code kind} inside our next load rather than a while after the last act: below zero, minus one
     * more than the milliseconds after the address is sent. A restart and the like keep their ordinary {@code gap}.
     */
    static long insideALoad(Random random, Kind kind, long gap) {
        if (kind == Kind.RESTART || kind == Kind.CRASH || kind == Kind.SETTLE) {
            return gap;
        }
        long[] offsets = {0, 50, 200, 500, 1_000, 3_000, 5_000, 6_000};
        return -1 - offsets[random.nextInt(offsets.length)];
    }

    Scenario with(List<Event> fewer) {
        return new Scenario(seed, rooms, List.copyOf(fewer));
    }

    String describe() {
        return "seed " + seed + ", " + rooms + " room(s)\n  "
            + events.stream().map(Event::toString).collect(Collectors.joining("\n  "));
    }
}
