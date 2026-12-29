package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Shrinks failing scenarios by leaving events out while the same rule still breaks, and lists each kind of failure
 * once: the rule together with the kinds of event left.
 */
final class Shrinker {

    /** How many failing seeds of a rule are shrunk; more by {@code -Drelay.model.shrink}. */
    private static final int SHRUNK = 3;

    private Shrinker() {
    }

    /** A broken rule without its room numbers. */
    static String signature(String what) {
        return what.replaceAll("room \\d", "room N");
    }

    static List<String> report(Map<String, List<Long>> broken) {
        List<String> report = new ArrayList<>();
        int shrunk = Integer.getInteger("relay.model.shrink", SHRUNK);
        broken.forEach((what, seeds) -> {
            report.add("RULE " + what + ": " + seeds.size() + " seed(s) " + seeds.stream().limit(20).toList());
            Set<String> seen = new java.util.HashSet<>();
            for (long seed : seeds.subList(0, Math.min(shrunk, seeds.size()))) {
                Scenario small = shrink(Scenario.of(seed), what);
                String kinds = small.events().stream().map(event -> event.kind().name()).distinct().sorted()
                    .collect(Collectors.joining(","));
                if (seen.add(kinds)) {
                    report.add("BROKEN " + what + " [" + kinds + "]\n  " + small.describe() + "\n  timeline:\n  "
                        + String.join("\n  ", Sim.run(small).timeline()));
                }
            }
        });
        return report;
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
