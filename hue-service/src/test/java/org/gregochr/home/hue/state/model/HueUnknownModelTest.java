package org.gregochr.home.hue.state.model;

import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Timeout;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/** ADR-0045's table as a model, against the real stream loop over random runs. */
// a real thread that waits for a lock no one will give up must fail the run, not hang it
@Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class HueUnknownModelTest {

    /** For long runs without the build: {@code java -Dmodel.seeds=20000 ... HueUnknownModelTest}. */
    public static void main(String[] args) {
        new HueUnknownModelTest().longRun();
        System.exit(0);
    }

    /** A stale timer's task ran before the catch-up raised the generation: a healthy stream was unknown for days. */
    @Test
    void aStaleTimerThatLosesTheRaceSaysNothingOfAHealthyStream() {
        clean(2381);
    }

    /** Offline was told ahead of the loss of the stream, so members were known on a bridge told offline. */
    @Test
    void offlineIsToldAfterTheLossOfTheStream() {
        clean(2);
    }

    /** The rest of the build's runs. */
    @Test
    void everyLabelIsTheTables() {
        for (long seed = 3; seed <= 40; seed++) {
            clean(seed);
        }
    }

    private static void clean(long seed) {
        HueRun run = HueRun.play(seed, HueScript.of(seed), true, false);
        assertThat(run.fault()).as("seed %s", seed).isNull();
        assertThat(run.judged()).isPositive();
    }

    /** Longer runs: {@code -Dmodel.seeds=20000}, {@code -Dmodel.base}, {@code -Dmodel.trace=<seed>}. */
    private void longRun() {
        long base = Long.getLong("model.base", 1L);
        int seeds = Integer.getInteger("model.seeds", 200);
        Long trace = Long.getLong("model.trace");
        if (trace != null) {
            show(trace, HueShrinker.shrink(trace, HueScript.of(trace)));
            return;
        }
        Map<String, List<Long>> broken = new LinkedHashMap<>();
        Map<String, Long> ambiguous = new TreeMap<>();
        long judged = 0;
        long started = System.nanoTime();
        for (long seed = base; seed < base + seeds; seed++) {
            HueRun run = HueRun.play(seed, HueScript.of(seed), true, Reds.wanted());
            if (Boolean.getBoolean("model.each")) {
                System.out.println("each " + seed + " " + run.judged() + " "
                    + (run.fault() == null ? "-" : run.fault().kind() + " " + run.fault().step()));
            }
            judged += run.judged();
            run.oracle.ambiguous.forEach((why, n) -> ambiguous.merge(why, n, Long::sum));
            if (run.fault() != null) {
                Reds.keep("hue-seed" + seed, run.log());
                broken.computeIfAbsent(run.fault().kind(), k -> new ArrayList<>()).add(seed);
            }
            if ((seed - base) % 1000 == 999) {
                System.out.println("... " + (seed - base + 1) + " seeds, " + broken.size() + " kinds, "
                    + (System.nanoTime() - started) / 1_000_000_000 + " s");
                broken.forEach((kind, list) -> System.out.println("    " + kind + " x" + list.size() + " first "
                    + list.subList(0, Math.min(5, list.size()))));
            }
        }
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
                .min(java.util.Comparator.comparingInt(s -> HueScript.of(s).size())).orElseThrow();
            show(seed, HueShrinker.shrink(seed, HueScript.of(seed)));
        });
        assertThat(broken.keySet()).isEmpty();
    }

    private static void show(long seed, List<HueScript.Step> steps) {
        HueRun run = HueRun.play(seed, steps, true, true);
        HueRun.Fault fault = run.fault();
        System.out.println("SEED " + seed + " order " + Hashes.ORDER
            + (fault == null ? " no fault" : " " + fault.kind() + " at step " + fault.step() + ": " + fault.detail()));
        steps.forEach(step -> System.out.println("    " + step + ","));
        int from = Math.max(0, run.log().size() - Integer.getInteger("model.tail", 80));
        run.log().subList(from, run.log().size()).forEach(line -> System.out.println("      " + line));
    }
}
