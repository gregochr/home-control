package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A seed means one run: the same story, line for line, however often it is played. */
class RelayModelRepeatTest {

    @Test
    void aSeedPlayedTwiceTellsTheSameStory() {
        for (long seed = 1; seed <= 48; seed++) {
            World first = Sim.run(Scenario.of(seed));
            World again = Sim.run(Scenario.of(seed));

            assertThat(again.timeline()).as("seed %d", seed).isEqualTo(first.timeline());
        }
    }
}
