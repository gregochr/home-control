package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.List;

/** Leaves steps out while the same kind of fault is still found. */
final class Shrinker {

    private Shrinker() {
    }

    static List<Script.Step> shrink(long seed, List<Script.Step> steps) {
        Run first = Run.play(seed, steps, true, false);
        if (first.fault == null) {
            return steps;
        }
        String kind = first.fault.kind();
        List<Script.Step> best = steps;
        for (int size = Math.max(1, best.size() / 2); size > 0; size /= 2) {
            boolean smaller = true;
            while (smaller) {
                smaller = false;
                for (int from = best.size() - size; from >= 0; from--) {
                    if (from + size > best.size()) {
                        continue;
                    }
                    List<Script.Step> fewer = new ArrayList<>(best);
                    fewer.subList(from, from + size).clear();
                    Run run = Run.play(seed, fewer, true, false);
                    if (run.fault != null && run.fault.kind().equals(kind)) {
                        best = fewer;
                        smaller = true;
                    }
                }
            }
        }
        return best;
    }
}
