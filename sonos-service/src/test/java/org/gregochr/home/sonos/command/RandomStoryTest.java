package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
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
        Map<String, Integer> byName = new TreeMap<>();
        int touched = 0;
        List<String> found = new ArrayList<>();
        int plainOnOwn = 0;
        int released = 0;
        for (long seed = 0; seed < SEEDS; seed++) {
            Set<String> excused = new TreeSet<>();
            Household.Lived lived = Household.lived(seed, excused, null, HouseholdWorld.Aim.NONE);
            plainOnOwn += lived.plainOnOwn();
            released += lived.releases() == 0 ? 0 : 1;
            String wrong = lived.wrong();
            if (wrong != null) {
                found.add(wrong);
            }
            touched += excused.isEmpty() ? 0 : 1;
            excused.forEach(name -> byName.merge(name, 1, Integer::sum));
            report("main", seed, excused);
        }
        System.out.println("stories " + SEEDS + ", red " + found.size() + ", with an excuse " + touched);
        System.out.println("stories: with a release " + released);
        System.out.println("stories: plain plays on the own address with no debt, not asked: " + plainOnOwn);
        printByName(byName);
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(System.out::println);
        }
        int withAny = touched;
        SoftAssertions.assertSoftly(all -> {
            all.assertThat(found).isEmpty();
            // Asserted whether or not there are reds (section 15).
            if (SEEDS == 4_000) {
                Excuses.assertWithin(all, SEEDS, withAny, byName);
            }
        });
    }

    /**
     * Section 13: a timed-out call that lands after a newer load of its address was answered, or in a new run, nearly
     * always. What it excuses is counted apart from the 5 in 100; every other verdict passes.
     */
    @Test
    void noStoryOfAStaleCallBreaksTheFourChecks() {
        int touched = 0;
        List<String> found = new ArrayList<>();
        for (long seed = 0; seed < 400; seed++) {
            Set<String> excused = new TreeSet<>();
            String wrong = Household.live(seed, excused, null, HouseholdWorld.Aim.STALE_CALL);
            report("stale", seed, excused);
            if (wrong != null) {
                found.add(wrong);
            }
            touched += excused.stream().anyMatch(name -> name.startsWith(Excuses.STALE)) ? 1 : 0;
        }
        System.out.println("targeted 400, red " + found.size() + ", excused by the stale call " + touched);
        long outside = found.stream().filter(wrong -> wrong.endsWith("past 10 min]")).count();
        long inside = found.size() - outside;
        System.out.println("targeted: red inside the 10 minutes " + inside + ", after a landing past them " + outside);
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(wrong -> System.out.println("stale " + wrong));
        }
        assertThat(found).isEmpty();
    }

    /**
     * Releases drawn at the old density, a release in nearly every story, as a second main run (section 15): what it
     * excuses is printed, not capped, and every other verdict passes.
     */
    @Test
    void noStoryFullOfReleasesBreaksTheFourChecks() {
        int touched = 0;
        List<String> found = new ArrayList<>();
        Map<String, Integer> byName = new TreeMap<>();
        for (long seed = 0; seed < SEEDS; seed++) {
            Set<String> excused = new TreeSet<>();
            String wrong = Household.live(seed, excused, null, HouseholdWorld.Aim.RELEASE);
            report("release", seed, excused);
            if (wrong != null) {
                found.add(wrong);
            }
            touched += excused.isEmpty() ? 0 : 1;
            excused.forEach(name -> byName.merge(name, 1, Integer::sum));
        }
        System.out.println("release " + SEEDS + ", red " + found.size() + ", with an excuse " + touched);
        byName.forEach((name, count) -> System.out.println("release excused " + count + " " + name));
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(wrong -> System.out.println("release " + wrong));
        }
        assertThat(found).isEmpty();
    }

    /**
     * Section 13: a station that opens and stops by itself on its own address, in nearly every story. Its excuse is
     * counted apart from the 5 in 100; every other verdict passes.
     */
    @Test
    void noStoryOfAStationThatStopsByItselfBreaksTheFourChecks() {
        int touched = 0;
        List<String> found = new ArrayList<>();
        for (long seed = 0; seed < 400; seed++) {
            Set<String> excused = new TreeSet<>();
            String wrong = Household.live(seed, excused, null, HouseholdWorld.Aim.SELF_STOP);
            report("self", seed, excused);
            if (wrong != null) {
                found.add(wrong);
            }
            touched += excused.contains(Excuses.SELF_STOPPED) ? 1 : 0;
        }
        System.out.println("self-stop 400, red " + found.size() + ", excused by the station " + touched);
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(wrong -> System.out.println("self " + wrong));
        }
        assertThat(found).isEmpty();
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
        int touched = 0;
        List<String> found = new ArrayList<>();
        Map<String, Integer> byName = new TreeMap<>();
        for (long seed = 0; seed < 400; seed++) {
            Set<String> excused = new TreeSet<>();
            String wrong = Household.live(seed, excused, null, HouseholdWorld.Aim.INSIDE);
            report("inside", seed, excused);
            if (wrong != null) {
                found.add(wrong);
            }
            touched += excused.isEmpty() ? 0 : 1;
            excused.forEach(name -> byName.merge(name, 1, Integer::sum));
        }
        System.out.println("inside 400, red " + found.size() + ", with an excuse " + touched);
        byName.forEach((name, count) -> System.out.println("inside excused " + count + " " + name));
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(wrong -> System.out.println("inside " + wrong));
        }
        assertThat(found).isEmpty();
    }

    /** With {@code stories.report}, names each excused seed, so that two counts can be compared seed by seed. */
    private static void report(String run, long seed, Set<String> excused) {
        if (Boolean.getBoolean("stories.report")) {
            excused.forEach(name -> System.out.println("excused-seed " + run + " " + seed + " " + name));
        }
    }
}
