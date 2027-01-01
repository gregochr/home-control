package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** A run's steps, drawn from its seed. Each step carries its own seed, so leaving one out keeps the rest. */
final class Script {

    enum Kind {
        APP_MEDIA, APP_PAUSE, VOLUME, MUTE, FAVOURITES_EDIT,
        DELIVER, DELIVER_ALL, LOSE, GARBLE,
        ADVANCE, RUN, DRAIN,
        ANSWER, SPEAKER, GROUP, UNGROUP, LEAVE, RETURN, REBOOT,
        FAIL_BROWSE, FAIL_TOPOLOGY, FAIL_READ, RESTART,
        OUTAGE, RECOVER,
        /** Both clocks go on by more than a lease with nothing run: a host that slept. */
        SUSPEND,
        /** The wall clock alone is put forward by more than a lease. */
        CLOCK_STEP,
        /** The wall clock, put forward, is put back again. */
        CLOCK_BACK,
        /** This service plays a stream. */
        PLAY
    }

    private static final int[] WEIGHTS = {
        4, 3, 4, 2, 2,
        6, 5, 4, 1,
        14, 3, 4,
        12, 9, 4, 3, 2, 3, 3,
        3, 4, 3, 1,
        3, 3,
        // the two that move the clocks are drawn apart, so that they leave every other draw of a seed as it was
        0, 0, 0,
        // the plays are drawn apart too
        0
    };

    /** {@code drain}: whether what is queued is run before the next step, or left for it to fall among. */
    record Step(Kind kind, int player, int value, long seed, boolean drain) {

        @Override
        public String toString() {
            return "new Step(Kind." + kind + ", " + player + ", " + value + ", " + seed + "L, " + drain + ")";
        }
    }

    private Script() {
    }

    /**
     * {@code -Dmodel.aim=e}: a read under way while its player leaves. {@code -Dmodel.aim=f}: nobody to ask, then
     * two back together. Short lists, without eventing. {@code -Dmodel.aim=c}: the general draws with eventing, and
     * the anchor's grouping read failed often. Null for the general draws.
     */
    static String aim = System.getProperty("model.aim");

    private static final Kind[] LEAVING = {Kind.LEAVE, Kind.LEAVE, Kind.RETURN, Kind.RETURN, Kind.ADVANCE,
        Kind.ADVANCE, Kind.ADVANCE, Kind.FAIL_READ, Kind.VOLUME, Kind.APP_MEDIA, Kind.RUN};

    private static final Kind[] AFTER_CHANGE = {Kind.ADVANCE, Kind.ANSWER, Kind.FAIL_TOPOLOGY, Kind.FAIL_BROWSE,
        Kind.SPEAKER, Kind.LOSE, Kind.ADVANCE, Kind.DELIVER, Kind.FAIL_READ};

    /** Whether the draws are one of the short eventing-off aims. */
    static boolean narrow() {
        return "e".equals(aim) || "f".equals(aim);
    }

    static List<Step> of(long seed) {
        if (narrow()) {
            return aimed(seed);
        }
        Random random = new Random(seed * 0x9E3779B97F4A7C15L + 17);
        int length = 8 + random.nextInt(40);
        List<Step> steps = new ArrayList<>();
        Random jumps = new Random(seed * 0x9E3779B97F4A7C15L + 7);
        Random plays = new Random(seed * 0x9E3779B97F4A7C15L + 11);
        int sum = java.util.Arrays.stream(WEIGHTS).sum();
        while (steps.size() < length) {
            int pick = random.nextInt(sum);
            int k = 0;
            while (pick >= WEIGHTS[k]) {
                pick -= WEIGHTS[k++];
            }
            Kind kind = Kind.values()[k];
            steps.add(step(random, kind));
            if ("c".equals(aim) && random.nextInt(3) == 0) {
                steps.add(step(random, Kind.FAIL_TOPOLOGY));
            }
            afterOutage(random, kind, steps);
            afterFailedRead(random, kind, steps);
            afterChange(random, kind, steps);
            jump(jumps, steps);
            if (plays.nextInt(12) == 0) {
                steps.add(step(plays, Kind.PLAY));
            }
        }
        return steps;
    }

    /**
     * One draw in twenty moves the clocks past every lease: often with events still on their way, or a change the app
     * makes and tells before any probe, and sometimes with the wall clock put back again before one.
     */
    private static void jump(Random jumps, List<Step> steps) {
        if (jumps.nextInt(20) != 0) {
            return;
        }
        boolean wallAlone = jumps.nextBoolean();
        steps.add(step(jumps, wallAlone ? Kind.CLOCK_STEP : Kind.SUSPEND));
        if (jumps.nextBoolean()) {
            steps.add(step(jumps, jumps.nextBoolean() ? Kind.VOLUME : Kind.APP_MEDIA));
        }
        if (jumps.nextInt(3) != 0) {
            steps.add(step(jumps, Kind.DELIVER_ALL));
        }
        if (wallAlone && jumps.nextInt(3) == 0) {
            steps.add(step(jumps, Kind.CLOCK_BACK));
        }
    }

    /** Nobody to ask for a while, then two back together, and trouble before the queue has caught up. */
    private static void afterOutage(Random random, Kind kind, List<Step> steps) {
        if (kind == Kind.OUTAGE) {
            steps.add(step(random, Kind.ADVANCE));
            steps.add(step(random, Kind.ADVANCE));
            steps.add(step(random, Kind.RECOVER));
        }
        if (kind == Kind.OUTAGE || kind == Kind.RECOVER) {
            steps.add(step(random, Kind.SPEAKER));
            steps.add(step(random, random.nextBoolean() ? Kind.FAIL_TOPOLOGY : Kind.ADVANCE));
        }
    }

    /** A failed read of the household's two sources, and the anchor gone before the next ask. */
    private static void afterFailedRead(Random random, Kind kind, List<Step> steps) {
        if ((kind == Kind.FAIL_BROWSE || kind == Kind.FAIL_TOPOLOGY) && random.nextInt(3) == 0) {
            steps.add(step(random, Kind.FAVOURITES_EDIT));
            steps.add(step(random, Kind.LEAVE));
        }
    }

    /** Trouble falls just after a change of anchor or group, and inside the recovery from it. */
    private static void afterChange(Random random, Kind kind, List<Step> steps) {
        boolean change = kind == Kind.SPEAKER || kind == Kind.GROUP || kind == Kind.LEAVE || kind == Kind.REBOOT;
        if (change && random.nextBoolean()) {
            for (int i = 1 + random.nextInt(4); i > 0; i--) {
                steps.add(step(random, AFTER_CHANGE[random.nextInt(AFTER_CHANGE.length)]));
            }
        }
    }

    private static List<Step> aimed(long seed) {
        Random random = new Random(seed * 0x9E3779B97F4A7C15L + 91);
        List<Step> steps = new ArrayList<>();
        if ("e".equals(aim)) {
            for (int i = 4 + random.nextInt(8); i > 0; i--) {
                steps.add(step(random, LEAVING[random.nextInt(LEAVING.length)]));
            }
            return steps;
        }
        steps.add(step(random, Kind.ADVANCE));
        steps.add(step(random, Kind.OUTAGE));
        for (int i = 1 + random.nextInt(3); i > 0; i--) {
            steps.add(step(random, Kind.ADVANCE));
        }
        steps.add(step(random, Kind.RECOVER));
        Kind[] after = {Kind.SPEAKER, Kind.RUN, Kind.ADVANCE, Kind.FAIL_TOPOLOGY, Kind.FAIL_BROWSE, Kind.RUN};
        for (int i = 2 + random.nextInt(5); i > 0; i--) {
            steps.add(step(random, after[random.nextInt(after.length)]));
        }
        return steps;
    }

    private static Step step(Random random, Kind kind) {
        return new Step(kind, 1 + random.nextInt(World.PLAYERS), random.nextInt(1000), random.nextInt(1_000_000),
            random.nextInt(4) != 0);
    }
}
