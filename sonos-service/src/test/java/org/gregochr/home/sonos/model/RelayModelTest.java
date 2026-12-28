package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

/**
 * Random runs of the relay's service against a model of the owner's rules (docs/STEP-11.md 3.5). By property:
 * {@code -Drelay.model.seeds=20000} runs that many seeds, from {@code -Drelay.model.from} on.
 */
class RelayModelTest {

    private static final long FIXED = 60;

    @Test
    void theRulesHoldOverRandomRuns() {
        long from = Long.getLong("relay.model.from", 1);
        long seeds = Long.getLong("relay.model.seeds", FIXED);
        if (System.getProperty("relay.model.show") != null) {
            show(System.getProperty("relay.model.show"));
            return;
        }
        Map<String, List<Long>> broken = new TreeMap<>();
        Map<String, Integer> ambiguous = new TreeMap<>();
        int ambiguousRuns = 0;
        long started = System.nanoTime();
        for (long seed = from; seed < from + seeds; seed++) {
            World world = Sim.run(Scenario.of(seed));
            for (String what : world.broken) {
                broken.computeIfAbsent(Shrinker.signature(what), key -> new ArrayList<>()).add(seed);
            }
            if (!world.truth.ambiguities().isEmpty()) {
                ambiguousRuns++;
                // Runs, not loads judged: each kind's share shows a rise of its own.
                world.truth.ambiguities().keySet().forEach(name -> ambiguous.merge(name, 1, Integer::sum));
            }
        }
        long took = (System.nanoTime() - started) / 1_000_000;
        System.out.println("relay model: " + seeds + " seeds in " + took + " ms, " + ambiguousRuns + " ambiguous "
            + ambiguous);
        ambiguous.forEach((name, runs) -> System.out.printf(Locale.ROOT, "  ambiguous %s: %.2f%% of runs%n", name,
            100.0 * runs / seeds));
        List<String> report = Shrinker.report(broken);
        report.forEach(System.out::println);
        assertThat(report).isEmpty();
    }

    /** Prints the timelines of seeds, comma-separated, for reading a failure. */
    private static void show(String seeds) {
        for (String seed : seeds.split(",")) {
            System.out.println("=== seed " + seed);
            Sim.run(Scenario.of(Long.parseLong(seed))).timeline().forEach(System.out::println);
        }
    }
}
