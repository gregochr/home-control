package org.gregochr.home.sonos.state.model;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Timeout;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/** ADR-0045's table as a model, against the real link over random runs. */
// a real thread that waits for a lock no one will give up must fail the run, not hang it
@Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SonosUnknownModelTest {

    /** For long runs without the build: {@code java -Dmodel.seeds=20000 ... SonosUnknownModelTest}. */
    public static void main(String[] args) {
        new SonosUnknownModelTest().longRun();
        System.exit(0);
    }

    /** The browse of the favourites that failed once waited for the next poll. */
    @Test
    void aFailedBrowseOfTheFavouritesIsAskedAgain() {
        clean(null, 2);
    }

    /** The old anchor's late failure was counted after the new anchor had been granted and read. */
    @Test
    void theOldAnchorsLateFailureSaysNothingOfTheNewOne() {
        clean(null, 44, 210);
    }

    /** A loss queued behind reports, and a lease that had run out taken as live. */
    @Test
    void aLossIsNotBehindTheReportsAndARunOutLeaseIsNotLive() {
        clean(null, 37, 69);
    }

    /** A read begun before its player left the topology ended after it, and was shown when the player came back. */
    @Test
    void aReadThatOutlivesItsPlayerRestoresNothing() {
        clean("e", 420);
        clean("f", 27);
    }

    /** Nobody to ask, two players back together, and the anchor failing before its turn was read. */
    @Test
    void theHouseholdIsAskedOfTheOtherWhenTheAnchorFails() {
        clean("f", 444);
    }

    /** The rest of the build's runs: a fixed few of the general draws and of each aimed one. */
    @Test
    void everyLabelIsTheTables() {
        // 5 goes red if a player's first word is told to the listeners and never written
        clean(null, 1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13);
        clean("e", 1, 2, 3);
        clean("f", 1, 2, 3);
    }

    private static void clean(String aim, long... seeds) {
        String before = Script.aim;
        Script.aim = aim;
        try {
            for (long seed : seeds) {
                Run run = Run.play(seed, Script.of(seed), true, false);
                assertThat(run.fault).as("seed %s, aim %s", seed, aim).isNull();
                assertThat(run.judged).isPositive();
            }
        } finally {
            Script.aim = before;
        }
    }

    /** Longer runs: {@code -Dmodel.seeds=20000}, {@code -Dmodel.base}, {@code -Dmodel.trace=<seed>}. */
    private void longRun() {
        long base = Long.getLong("model.base", 1L);
        int seeds = Integer.getInteger("model.seeds", 200);
        Long trace = Long.getLong("model.trace");
        String several = System.getProperty("model.traces");
        Long twice = Long.getLong("model.twice");
        if (trace != null) {
            show(trace, Shrinker.shrink(trace, Script.of(trace)));
        } else if (twice != null) {
            sameTwice(twice);
        } else if (several != null) {
            for (String seed : several.split(",")) {
                show(Long.parseLong(seed), Shrinker.shrink(Long.parseLong(seed), Script.of(Long.parseLong(seed))));
            }
        } else {
            new Tally(base, seeds).run();
        }
    }

    /** Plays one seed again and again, and says where two logs of it first part. */
    private static void sameTwice(long twice) {
        List<String> first = Run.play(twice, Script.of(twice), true, true).log();
        for (int i = 0; i < 6; i++) {
            List<String> again = Run.play(twice, Script.of(twice), true, true).log();
            int at = 0;
            while (at < Math.min(first.size(), again.size()) && first.get(at).equals(again.get(at))) {
                at++;
            }
            System.out.println("run " + i + ": " + first.size() + " and " + again.size() + " lines, same up to "
                + at);
            if (at < first.size()) {
                for (int j = Math.max(0, at - 6); j < at + 4; j++) {
                    System.out.println("   " + (j < first.size() ? first.get(j) : "-") + "   ||   "
                        + (j < again.size() ? again.get(j) : "-"));
                }
                break;
            }
        }
    }

    /** Many seeds, and what was found among them. */
    private static final class Tally {

        private final long base;
        private final int seeds;
        private final Map<String, List<Long>> broken = new LinkedHashMap<>();
        private final Map<String, Long> ambiguous = new TreeMap<>();
        private long judged;
        private final long started = System.nanoTime();

        private Tally(long base, int seeds) {
            this.base = base;
            this.seeds = seeds;
        }

        private void run() {
            for (long each = 0; each < seeds; each++) {
                // backwards too, to show that no seed hangs on those before it
                play(Boolean.getBoolean("model.reverse") ? base + seeds - 1 - each : base + each);
            }
            report();
        }

        private void play(long seed) {
            Run run = Run.play(seed, Script.of(seed), true, Reds.wanted());
            if (Boolean.getBoolean("model.each")) {
                System.out.println("each " + seed + " " + run.judged + " "
                    + (run.fault == null ? "-" : run.fault.kind() + " " + run.fault.step()));
            }
            judged += run.judged;
            run.ambiguous.forEach((why, n) -> ambiguous.merge(why, n, Long::sum));
            if (run.fault != null) {
                Reds.keep("sonos-" + Script.aim + "-seed" + seed, run.log());
                broken.computeIfAbsent(run.fault.kind(), k -> new ArrayList<>()).add(seed);
            }
            if ((seed - base) % 100 == 99) {
                System.out.println("... " + (seed - base + 1) + " seeds, " + broken.size() + " kinds, "
                    + (System.nanoTime() - started) / 1_000_000_000 + " s");
                broken.forEach((kind, list) -> System.out.println("    " + kind + " x" + list.size() + " first "
                    + list.subList(0, Math.min(5, list.size()))));
            }
        }

        private void report() {
            System.out.println("seeds " + base + ".." + (base + seeds - 1) + ", members judged " + judged + ", took "
                + (System.nanoTime() - started) / 1_000_000 + " ms");
            for (Map.Entry<String, Long> entry : ambiguous.entrySet()) {
                System.out.printf("  either: %s %d (%.2f%%)%n", entry.getKey(), entry.getValue(),
                    100.0 * entry.getValue() / Math.max(1, judged));
            }
            broken.forEach((kind, list) -> {
                System.out.println("KIND " + kind + " order " + Hashes.ORDER + ": " + list.size() + " seed(s) "
                    + list.subList(0, Math.min(10, list.size())));
            });
            int shrunk = Integer.getInteger("model.shrink", 12);
            broken.entrySet().stream().limit(shrunk).forEach(entry -> {
                long seed = entry.getValue().stream()
                    .min(java.util.Comparator.comparingInt(s -> Script.of(s).size())).orElseThrow();
                show(seed, Shrinker.shrink(seed, Script.of(seed)));
            });
            assertThat(broken.keySet()).isEmpty();
        }
    }

    private static void show(long seed, List<Script.Step> steps) {
        Run run = Run.play(seed, steps, true, true);
        System.out.println("SEED " + seed + " order " + Hashes.ORDER + (run.fault == null ? " no fault"
            : " " + run.fault.kind() + " at step "
            + run.fault.step() + ": " + run.fault.detail()));
        steps.forEach(step -> System.out.println("    " + step + ","));
        int from = Math.max(0, run.log().size() - Integer.getInteger("model.tail", 80));
        run.log().subList(from, run.log().size()).forEach(line -> System.out.println("      " + line));
    }
}
