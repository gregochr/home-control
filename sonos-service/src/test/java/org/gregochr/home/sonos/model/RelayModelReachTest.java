package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

/** What the random runs are worth: they still come to each kind of thing that only rare orders reach. */
class RelayModelReachTest {

    @Test
    void theFirstSeedsReachEachKindOfRareEvent() {
        Set<String> reached = new TreeSet<>();
        for (long seed = 1; seed <= 600; seed++) {
            reached.addAll(Sim.run(Scenario.of(seed)).reached);
        }

        assertThat(reached).containsExactly("a lost stop report", "a quiet swap and then a start in the app",
            "hours of quiet", "late landing", "late landing of an older load", "two stations");
    }
}
