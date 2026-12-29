package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * Version 3, sections 10 and 11: the decision in the loop. Seeded random stories, and after every send three checks
 * by the story's own diary: not late, not after quiet, not without end. {@code -Dstories.seeds} sets how many;
 * {@code -Dstories.seed} traces one.
 */
class RandomStoryTest {

    private static final int SEEDS = Integer.getInteger("stories.seeds", 4_000);

    /** What falls outside a check, by name, with the most of it that 4,000 stories may hold. */
    private static final Map<String, Integer> COULD_NOT_KNOW = Map.of();

    @Test
    void noStoryBreaksTheThreeChecks() {
        Long one = Long.getLong("stories.seed");
        if (one != null) {
            StringBuilder log = new StringBuilder();
            String found = Household.live(one, Diary.counts(), log);
            System.out.println(log);
            assertThat(found).isNull();
            return;
        }
        Map<String, Integer> counted = Diary.counts();
        List<String> found = new ArrayList<>();
        for (long seed = 0; seed < SEEDS; seed++) {
            String wrong = Household.live(seed, counted, null);
            if (wrong != null) {
                found.add(wrong);
            }
        }
        if (Boolean.getBoolean("stories.report")) {
            System.out.println("counted: " + counted);
            found.forEach(System.out::println);
        }
        assertThat(found).isEmpty();
        if (SEEDS == 4_000) {
            assertThat(counted.keySet()).as("what no service could know").isSubsetOf(COULD_NOT_KNOW.keySet());
            counted.forEach((name, count) -> assertThat(count).as(name).isLessThanOrEqualTo(COULD_NOT_KNOW.get(name)));
        }
    }
}
