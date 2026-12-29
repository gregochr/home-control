package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;

/**
 * Version 3, sections 10 and 11: the decision in the loop. Seeded random stories, and after every send three checks
 * by the story's own diary: not late, not after quiet, not without end. {@code -Dstories.seeds} sets how many;
 * {@code -Dstories.seed} traces one.
 */
class RandomStoryTest {

    private static final int SEEDS = Integer.getInteger("stories.seeds", 4_000);

    @Test
    void noStoryBreaksTheThreeChecks() {
        Long one = Long.getLong("stories.seed");
        if (one != null) {
            StringBuilder log = new StringBuilder();
            String found = Household.live(one, new TreeSet<>(), log);
            System.out.println(log);
            assertThat(found).isNull();
            return;
        }
        StoryRun run = new StoryRun("main", SEEDS, HouseholdWorld.Aim.NONE).live(_ -> true);
        System.out.println("stories " + SEEDS + ", red " + run.found.size() + ", with an excuse " + run.touched);
        System.out.println("stories: with a release " + run.released);
        System.out.println("stories: plain plays on the own address with no debt, not asked: " + run.plainOnOwn);
        printByName(run.byName);
        // Asserted whether or not there are reds (section 15).
        List<String> over = SEEDS == 4_000 ? Excuses.over(SEEDS, run.touched, run.byName) : List.of();
        run.write(over);
        SoftAssertions.assertSoftly(all -> {
            all.assertThat(run.found).isEmpty();
            Excuses.assertWithin(all, over);
        });
    }

    /**
     * Section 13: a timed-out call that lands after a newer load of its address was answered, or in a new run, nearly
     * always. What it excuses is counted apart from the 5 in 100; every other verdict passes.
     */
    @Test
    void noStoryOfAStaleCallBreaksTheFourChecks() {
        StoryRun run = new StoryRun("stale", 400, HouseholdWorld.Aim.STALE_CALL)
            .live(name -> name.startsWith(Excuses.STALE));
        System.out.println("targeted 400, red " + run.found.size() + ", excused by the stale call " + run.touched);
        long outside = run.found.stream().filter(wrong -> wrong.endsWith("past 10 min]")).count();
        System.out.println("targeted: red inside the 10 minutes " + (run.found.size() - outside)
            + ", after a landing past them " + outside);
        run.write(List.of());
        assertThat(run.found).isEmpty();
    }

    /**
     * Releases drawn at the old density, a release in nearly every story, as a second main run (section 15): what it
     * excuses is printed, not capped, and every other verdict passes.
     */
    @Test
    void noStoryFullOfReleasesBreaksTheFourChecks() {
        StoryRun run = new StoryRun("release", SEEDS, HouseholdWorld.Aim.RELEASE).live(_ -> true);
        System.out.println("release " + SEEDS + ", red " + run.found.size() + ", with an excuse " + run.touched);
        run.byName.forEach((name, count) -> System.out.println("release excused " + count + " " + name));
        run.write(List.of());
        assertThat(run.found).isEmpty();
    }

    /**
     * Section 13: a station that opens and stops by itself on its own address, in nearly every story. Its excuse is
     * counted apart from the 5 in 100; every other verdict passes.
     */
    @Test
    void noStoryOfAStationThatStopsByItselfBreaksTheFourChecks() {
        StoryRun run = new StoryRun("self", 400, HouseholdWorld.Aim.SELF_STOP)
            .live(Excuses.SELF_STOPPED::equals);
        System.out.println("self-stop 400, red " + run.found.size() + ", excused by the station " + run.touched);
        run.write(List.of());
        assertThat(run.found).isEmpty();
    }

    /** What no service could know first, then, under their own heading, the limits we chose (section 11). */
    private static void printByName(Map<String, Integer> byName) {
        byName.forEach((name, count) -> {
            if (!name.startsWith(Excuses.LIMIT)) {
                System.out.println("excused " + count + " " + name);
            }
        });
        System.out.println("stories: limits we chose:");
        byName.forEach((name, count) -> {
            if (name.startsWith(Excuses.LIMIT)) {
                System.out.println("excused " + count + " " + name);
            }
        });
    }

    /**
     * Sections 13 and 14: what comes late from the stamp to the memory, drawn thickly in a run of its own. What it
     * excuses is printed, not capped; every other verdict passes.
     */
    @Test
    void noStoryOfLateStampsBreaksTheFourChecks() {
        StoryRun run = new StoryRun("inside", 400, HouseholdWorld.Aim.INSIDE).live(_ -> true);
        System.out.println("inside 400, red " + run.found.size() + ", with an excuse " + run.touched);
        run.byName.forEach((name, count) -> System.out.println("inside excused " + count + " " + name));
        run.write(List.of());
        assertThat(run.found).isEmpty();
    }
}
