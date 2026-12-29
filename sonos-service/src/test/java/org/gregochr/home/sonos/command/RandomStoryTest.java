package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

/**
 * Version 3, sections 10 and 11: the decision in the loop. Seeded random stories, and after every send three checks
 * by the story's own diary: not late, not after quiet, not without end. {@code -Dstories.seeds} sets how many;
 * {@code -Dstories.seed} traces one.
 */
class RandomStoryTest {

    private static final int SEEDS = Integer.getInteger("stories.seeds", 4_000);

    /** What a check did not give a verdict on, by name, with the most of 4,000 stories it may touch. */
    private static final Map<String, Integer> COULD_NOT_KNOW = Map.ofEntries(
        Map.entry("a station dead under a restore that was seen opening", 20),
        Map.entry("a station that opens and stops by itself with a report", 13),
        Map.entry("a timed-out call lands that nothing could know for ours: its address used up, or a new run", 28),
        Map.entry("not someone's by section 3: a new run", 21),
        Map.entry("not someone's by section 3: it reads as that call landing", 3),
        Map.entry("not someone's by section 3: moved, nobody connected yet", 16),
        Map.entry("not someone's by section 3: our relay dropped the listener", 9),
        Map.entry("not someone's by section 3: our station failed", 8),
        Map.entry("not someone's by section 3: out of reach, nothing sounded since", 38),
        Map.entry("unknowable: a lost act, gone before it was seen", 15),
        Map.entry("unknowable: a lost pause, found after a play that never arrived", 7),
        Map.entry("unknowable: a stop never seen moving since the answer", 12),
        Map.entry("unknowable: a stop read after our station failed", 4),
        Map.entry("unknowable: a stop read after out of reach, nothing sounded since", 7),
        Map.entry("unknowable: the report that it played is still on its way", 4));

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
        byName.forEach((name, count) -> System.out.println("excused " + count + " " + name));
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(System.out::println);
        }
        assertThat(found).isEmpty();
        if (SEEDS == 4_000) {
            assertThat(touched).as("stories with any excuse: 5 in 100").isLessThanOrEqualTo(SEEDS / 20);
            assertThat(byName.keySet()).as("what no service could know").isSubsetOf(COULD_NOT_KNOW.keySet());
            byName.forEach((name, count) -> assertThat(count).as(name).isLessThanOrEqualTo(COULD_NOT_KNOW.get(name)));
        }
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
            touched += excused.stream().anyMatch(name -> name.startsWith(Diary.STALE)) ? 1 : 0;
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
     * Releases, drawn thickly in a run of their own: what a shutdown or a kill excuses is counted apart, and every
     * other verdict passes.
     */
    @Test
    void noStoryFullOfReleasesBreaksTheFourChecks() {
        int touched = 0;
        List<String> found = new ArrayList<>();
        Map<String, Integer> byName = new TreeMap<>();
        for (long seed = 0; seed < 400; seed++) {
            Set<String> excused = new TreeSet<>();
            String wrong = Household.live(seed, excused, null, HouseholdWorld.Aim.RELEASE);
            report("release", seed, excused);
            if (wrong != null) {
                found.add(wrong);
            }
            touched += excused.isEmpty() ? 0 : 1;
            excused.forEach(name -> byName.merge(name, 1, Integer::sum));
        }
        System.out.println("release 400, red " + found.size() + ", with an excuse " + touched);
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
            touched += excused.contains("a station that opens and stops by itself with a report") ? 1 : 0;
        }
        System.out.println("self-stop 400, red " + found.size() + ", excused by the station " + touched);
        if (Boolean.getBoolean("stories.report")) {
            found.forEach(wrong -> System.out.println("self " + wrong));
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
