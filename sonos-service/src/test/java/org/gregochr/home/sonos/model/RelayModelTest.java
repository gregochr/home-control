package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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
        Map<String, List<Long>> broken = new TreeMap<>();
        Map<String, Integer> ambiguous = new TreeMap<>();
        int ambiguousRuns = 0;
        long started = System.nanoTime();
        for (long seed = from; seed < from + seeds; seed++) {
            World world = Sim.run(Scenario.of(seed));
            for (String what : world.broken) {
                broken.computeIfAbsent(signature(what), key -> new ArrayList<>()).add(seed);
            }
            if (!world.truth.ambiguities().isEmpty()) {
                ambiguousRuns++;
                world.truth.ambiguities().forEach((name, count) -> ambiguous.merge(name, 1, Integer::sum));
            }
        }
        long took = (System.nanoTime() - started) / 1_000_000;
        Map<String, String> report = new LinkedHashMap<>();
        broken.forEach((what, failed) -> report.put(what, failed.size() + " time(s), e.g. " + shortest(failed, what)));
        System.out.println("relay model: " + seeds + " seeds in " + took + " ms, " + ambiguousRuns + " ambiguous " + ambiguous);
        report.forEach((what, how) -> System.out.println("BROKEN " + what + ": " + how));
        assertThat(report).isEmpty();
    }

    /** A broken rule without its room numbers, so that one kind of failure is listed once. */
    private static String signature(String what) {
        return what.replaceAll("room \\d", "room N");
    }

    /** The shrunk scenario of the shortest of the first few failing seeds, with its timeline. */
    private static String shortest(List<Long> seeds, String what) {
        Scenario best = null;
        for (long seed : seeds.subList(0, Math.min(5, seeds.size()))) {
            Scenario shrunk = shrink(Scenario.of(seed), what);
            if (best == null || shrunk.events().size() < best.events().size()) {
                best = shrunk;
            }
        }
        return best.describe() + "\n  timeline:\n  " + String.join("\n  ", Sim.run(best).timeline());
    }

    private static boolean fails(Scenario scenario, String what) {
        return Sim.run(scenario).broken.stream().anyMatch(found -> signature(found).equals(what));
    }

    static Scenario shrink(Scenario scenario, String what) {
        Scenario best = scenario;
        boolean smaller = true;
        while (smaller) {
            smaller = false;
            for (int i = best.events().size() - 1; i >= 0; i--) {
                List<Scenario.Event> fewer = new ArrayList<>(best.events());
                fewer.remove(i);
                if (fails(best.with(fewer), what)) {
                    best = best.with(fewer);
                    smaller = true;
                    break;
                }
            }
        }
        return best;
    }
}
