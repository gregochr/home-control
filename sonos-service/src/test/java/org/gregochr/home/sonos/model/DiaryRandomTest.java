package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.LongFunction;
import java.util.function.Predicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Version 3, section 11: the ideal service, which follows the text, over random evenings, judged by the test's own
 * diary. {@code -Drelay.diary.seeds=4000} runs that many; {@code -Drelay.diary.show=12} prints seeds.
 */
class DiaryRandomTest {

    private static final long FIXED = 400;
    private static final int TARGETED = 400;
    /** How far a broken rule is looked for. */
    private static final long SEARCHED = 4000;
    /**
     * Version 3, section 11: the test fails "if a name it doesn't list turns up or a count jumps". The most runs each
     * excuse may touch, per 4,000 of the main run; a smaller run is given its share and {@link #SPARE} more.
     */
    private static final Map<String, Integer> MAIN = Map.ofEntries(
        Map.entry(Diary.OUT_OF_REACH_ACT, 80), Map.entry(Diary.OPEN_DIRECT_PLAY, 50),
        Map.entry(Diary.STOPPED_BY_ITSELF, 45), Map.entry(Diary.UNSEEN_SOUND, 30), Map.entry(Diary.LATE_LANDING, 28),
        Map.entry(Diary.UNDELIVERED, 15), Map.entry(Diary.ACROSS_A_RESTART, 15),
        Map.entry(Diary.STOP_AS_OURS_ENDS, 14), Map.entry(Diary.MOVE_UNCONNECTED, 10),
        Map.entry(Diary.AFTER_THE_RUN, 5), Map.entry(Diary.LANDED_LATE, 5), Map.entry(Diary.LOST_THEN_TROUBLE, 5),
        Map.entry(Diary.SILENCE_FORGOTTEN, 5));
    private static final int SPARE = 5;
    /** The same for each targeted run, of its 400. */
    private static final Map<String, Integer> OLD_CALL = Map.of(Diary.LATE_LANDING, 200, Diary.OUT_OF_REACH_ACT, 15,
        Diary.UNSEEN_SOUND, 10, Diary.OPEN_DIRECT_PLAY, 9, Diary.STOPPED_BY_ITSELF, 6, Diary.UNDELIVERED, 5,
        Diary.MOVE_UNCONNECTED, 5, Diary.STOP_AS_OURS_ENDS, 5);
    private static final Map<String, Integer> STATION_STOPS = Map.of(Diary.STOPPED_BY_ITSELF, 210,
        Diary.OUT_OF_REACH_ACT, 15, Diary.OPEN_DIRECT_PLAY, 10, Diary.LATE_LANDING, 6, Diary.ACROSS_A_RESTART, 6,
        Diary.UNSEEN_SOUND, 6);

    /** Each of the four checks can fail: a rule broken on purpose, found by the evenings every run plays. */
    @ParameterizedTest
    @CsvSource({"NEVER_EXPIRES, LATE", "DATES_FROM_THE_EVENT, LATE", "NO_SILENCE, AFTER_QUIET", "NO_LIMIT, WITHOUT_END",
        "FORGETS_FAILED, FORGOTTEN"})
    void aBrokenRuleIsFound(IdealService.Flaw flaw, Diary.Check check) {
        for (long seed = 1; seed <= FIXED; seed++) {
            if (red(play(seed, flaw), check) && !red(play(seed, IdealService.Flaw.NONE), check)) {
                System.out.println("diary: " + flaw + " is found by " + check + " at seed " + seed);
                return;
            }
        }
        fail(flaw + " was not found by " + check + " in " + FIXED + " evenings");
    }

    /**
     * Version 3, section 13's targeted runs: what the main run draws thinly, drawn thickly. Each one's excuse rate is
     * its own and under no ceiling; every verdict nothing excuses must pass.
     */
    @Test
    void anOldCallThatLandsLateBreaksNothingThatIsNotExcused() {
        targeted("old call", Scenes::withOldCall, diary -> diary.oldCalls > 0, OLD_CALL);
    }

    @Test
    void aStationThatStopsByItselfBreaksNothingThatIsNotExcused() {
        targeted("station stops", Scenes::withStationStopping, diary -> diary.stoppedByItself > 0, STATION_STOPS);
    }

    private static void targeted(String label, LongFunction<RandomEvenings> script, Predicate<EveningDiary> happened,
            Map<String, Integer> most) {
        Map<String, List<Long>> broken = new TreeMap<>();
        Map<String, Integer> excused = new TreeMap<>();
        int runs = 0;
        int excusedRuns = 0;
        long seed = 0;
        while (runs < TARGETED && seed < SEARCHED) {
            seed++;
            EveningDiary diary = play(script.apply(seed), IdealService.Flaw.NONE);
            if (happened.test(diary)) {
                runs++;
                excusedRuns += tally(seed, diary.diary.verdicts(), broken, excused) ? 1 : 0;
            }
        }
        System.out.println(label + ": " + runs + " runs where it happened, of " + seed + " evenings; " + excusedRuns
            + " with an excuse " + excused);
        broken.forEach((what, at) -> System.out.println(label + " red " + what + ": " + at.size() + " seeds "
            + at.subList(0, Math.min(at.size(), 12))));
        assertThat(runs).isEqualTo(TARGETED);
        assertThat(broken).as("verdicts nothing excuses").isEmpty();
        noJump(excused, most);
    }

    private static void noJump(Map<String, Integer> excused, Map<String, Integer> most) {
        excused.forEach((name, count) -> {
            assertThat(most).as("the excuses this run lists").containsKey(name);
            assertThat(count).as("runs excused by %s", name).isLessThanOrEqualTo(most.get(name));
        });
    }

    /** Sorts a run's verdicts; whether it has an excuse, the open question not counting. */
    private static boolean tally(long seed, List<Diary.Verdict> verdicts, Map<String, List<Long>> broken,
            Map<String, Integer> excused) {
        Set<String> names = new TreeSet<>();
        for (Diary.Verdict verdict : verdicts) {
            if (verdict.excuse() == null) {
                List<Long> at = broken.computeIfAbsent(verdict.check().name(), key -> new ArrayList<>());
                if (at.isEmpty() || at.get(at.size() - 1) != seed) {
                    at.add(seed);
                }
            } else {
                names.add(verdict.excuse());
            }
        }
        names.forEach(name -> excused.merge(name, 1, Integer::sum));
        return names.stream().anyMatch(name -> !name.equals(Diary.OPEN_DIRECT_PLAY));
    }

    private static boolean red(EveningDiary diary, Diary.Check check) {
        return diary.diary.verdicts().stream().anyMatch(each -> each.check() == check && each.excuse() == null);
    }

    /** What the random evenings must keep reaching. */
    private static void reached(EveningDiary diary, Map<String, Integer> reached) {
        reached.merge("restores onto a dead station after an unheard press", diary.deadAfterPress, Integer::sum);
        reached.merge("restores onto a dead station with no press", diary.deadWithout, Integer::sum);
        reached.merge("speakers that died with a call unanswered", diary.diedWithACallOut, Integer::sum);
        reached.merge("sends refused as the speaker was away", diary.refusedAsAway, Integer::sum);
    }

    /** One random evening, played by the ideal service with a flaw or none. */
    static EveningDiary play(long seed, IdealService.Flaw flaw) {
        return play(new RandomEvenings(seed), flaw);
    }

    private static EveningDiary play(RandomEvenings script, IdealService.Flaw flaw) {
        EveningDiary diary = new EveningDiary();
        EveningPlayer.play(script.evening(), script, false, diary, flaw);
        return diary;
    }

    @Test
    void theIdealServicePassesAllFourChecks() {
        String show = System.getProperty("relay.diary.show");
        if (show != null) {
            // Of the main run, or with -Drelay.diary.script=old or =stopping of a targeted one.
            String which = System.getProperty("relay.diary.script", "main");
            LongFunction<RandomEvenings> scripts = which.equals("old") ? Scenes::withOldCall
                : which.equals("stopping") ? Scenes::withStationStopping : RandomEvenings::new;
            for (String seed : show.split(",")) {
                List<Object> steps = new ArrayList<>();
                RandomEvenings script = scripts.apply(Long.parseLong(seed));
                EveningDiary diary = play(script, IdealService.Flaw.NONE);
                steps.add(script.evening().start());
                steps.addAll(script.given());
                System.out.println("=== seed " + seed);
                steps.forEach(System.out::println);
                diary.sends.forEach(System.out::println);
                diary.diary.verdicts()
                    .forEach(each -> System.out.println("!! " + each + " at " + diary.second(each.at())));
            }
            return;
        }
        long seeds = Long.getLong("relay.diary.seeds", FIXED);
        Map<String, List<Long>> broken = new TreeMap<>();
        Map<String, Integer> excused = new TreeMap<>();
        int excusedRuns = 0;
        Map<String, Integer> reached = new TreeMap<>();
        for (long seed = 1; seed <= seeds; seed++) {
            List<Diary.Verdict> verdicts;
            try {
                EveningDiary diary = play(seed, IdealService.Flaw.NONE);
                verdicts = diary.diary.verdicts();
                reached(diary, reached);
            } catch (RuntimeException e) {
                broken.computeIfAbsent("CRASH " + e, key -> new ArrayList<>()).add(seed);
                continue;
            }
            excusedRuns += tally(seed, verdicts, broken, excused) ? 1 : 0;
        }
        System.out.println("diary: " + seeds + " random evenings, " + excusedRuns + " with an excuse " + excused);
        broken.forEach((what, at) -> System.out.println("diary red " + what + ": " + at.size() + " seeds "
            + at.subList(0, Math.min(at.size(), 12))));
        reached.forEach((what, times) -> assertThat(times).as(what).isPositive());
        System.out.println("diary: reached " + reached);
        assertThat(broken).as("verdicts nothing excuses").isEmpty();
        assertThat(excusedRuns * 100.0 / seeds).as("per cent of runs with an excuse")
            .isLessThanOrEqualTo(5.0);
        Map<String, Integer> most = new TreeMap<>();
        MAIN.forEach((name, of4000) -> most.put(name, seeds >= SEARCHED ? (int) (of4000 * seeds / SEARCHED)
            : (int) (of4000 * seeds / SEARCHED) + SPARE));
        noJump(excused, most);
    }
}
