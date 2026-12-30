package org.gregochr.home.hue.state.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A run's steps, drawn from its seed. Each step carries its own seed, so leaving one out keeps the rest. */
final class HueScript {

    enum Kind {
        CHANGE, SILENT_CHANGE, ADVANCE, TICK, STREAM_DROP, STREAM_FAIL, MODE, HEAL,
        FAIL_READ, SLOW_READ, FLOOD, PROBE, RECONCILE, TOPOLOGY, RESTART, RESUME
    }

    private static final int[] WEIGHTS = {5, 5, 12, 4, 9, 4, 8, 7, 4, 3, 2, 6, 5, 3, 1, 3};

    record Step(Kind kind, int value, long seed) {

        @Override
        public String toString() {
            return "new Step(Kind." + kind + ", " + value + ", " + seed + "L)";
        }
    }

    private HueScript() {
    }

    static List<Step> of(long seed) {
        Random random = new Random(seed * 0x9E3779B97F4A7C15L + 29);
        int length = 6 + random.nextInt(36);
        List<Step> steps = new ArrayList<>();
        int sum = java.util.Arrays.stream(WEIGHTS).sum();
        while (steps.size() < length) {
            int pick = random.nextInt(sum);
            int k = 0;
            while (pick >= WEIGHTS[k]) {
                pick -= WEIGHTS[k++];
            }
            Kind kind = Kind.values()[k];
            steps.add(step(random, kind));
            follow(random, kind, steps);
        }
        return steps;
    }

    /** Stories that single draws would seldom tell. */
    private static void follow(Random random, Kind kind, List<Step> steps) {
        // quiet differences, a reconciliation that stands part-way, and a catch-up before it goes on
        if (kind == Kind.SILENT_CHANGE && random.nextInt(3) == 0) {
            Kind[] story = {Kind.SILENT_CHANGE, random.nextBoolean() ? Kind.TOPOLOGY : Kind.RECONCILE,
                Kind.RESUME, Kind.STREAM_DROP, Kind.ADVANCE, Kind.RESUME, Kind.RESUME};
            for (Kind then : story) {
                steps.add(step(random, then));
            }
        }
        // trouble in pairs: what falls inside the recovery from a loss
        if ((kind == Kind.STREAM_DROP || kind == Kind.STREAM_FAIL || kind == Kind.MODE || kind == Kind.FLOOD)
                && random.nextBoolean()) {
            Kind[] after = {Kind.ADVANCE, Kind.TICK, Kind.MODE, Kind.PROBE, Kind.HEAL, Kind.STREAM_DROP,
                Kind.FAIL_READ, Kind.SLOW_READ, Kind.CHANGE, Kind.RECONCILE};
            for (int i = 1 + random.nextInt(4); i > 0; i--) {
                steps.add(step(random, after[random.nextInt(after.length)]));
            }
        }
    }

    private static Step step(Random random, Kind kind) {
        return new Step(kind, random.nextInt(1000), random.nextInt(1_000_000));
    }
}
