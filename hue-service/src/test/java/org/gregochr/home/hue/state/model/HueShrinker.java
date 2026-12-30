package org.gregochr.home.hue.state.model;

import java.util.ArrayList;
import java.util.List;

/** Leaves steps out while the same kind of fault is still found. */
final class HueShrinker {

    private HueShrinker() {
    }

    static List<HueScript.Step> shrink(long seed, List<HueScript.Step> steps) {
        HueRun first = HueRun.play(seed, steps, true, false);
        if (first.fault() == null) {
            return steps;
        }
        String kind = first.fault().kind();
        List<HueScript.Step> best = steps;
        for (int size = Math.max(1, best.size() / 2); size > 0; size /= 2) {
            boolean smaller = true;
            while (smaller) {
                smaller = false;
                for (int from = best.size() - size; from >= 0; from--) {
                    if (from + size > best.size()) {
                        continue;
                    }
                    List<HueScript.Step> fewer = new ArrayList<>(best);
                    fewer.subList(from, from + size).clear();
                    HueRun run = HueRun.play(seed, fewer, true, false);
                    if (run.fault() != null && run.fault().kind().equals(kind)) {
                        best = fewer;
                        smaller = true;
                    }
                }
            }
        }
        return best;
    }
}
