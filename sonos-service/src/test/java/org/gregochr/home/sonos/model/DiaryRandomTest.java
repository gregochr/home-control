package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Version 3, section 11: the ideal service, which follows the text, over random evenings, judged by the test's own
 * diary. {@code -Drelay.diary.seeds=4000} runs that many; {@code -Drelay.diary.show=12} prints seeds.
 */
class DiaryRandomTest {

    private static final long FIXED = 400;
    /** How far a broken rule is looked for. */
    private static final long SEARCHED = 4000;

    /** Each of the four checks can fail: one rule broken on purpose, found by the random evenings. */
    @ParameterizedTest
    @CsvSource({"NEVER_EXPIRES, LATE", "NO_SILENCE, AFTER_QUIET", "NO_LIMIT, WITHOUT_END",
        "FORGETS_FAILED, FORGOTTEN"})
    void aBrokenRuleIsFound(IdealService.Flaw flaw, Diary.Check check) {
        for (long seed = 1; seed <= SEARCHED; seed++) {
            if (red(play(seed, flaw, null), check) && !red(play(seed, IdealService.Flaw.NONE, null), check)) {
                System.out.println("diary: " + flaw + " is found by " + check + " at seed " + seed);
                return;
            }
        }
        fail(flaw + " was not found by " + check + " in " + SEARCHED + " evenings");
    }

    private static boolean red(EveningDiary diary, Diary.Check check) {
        return diary.diary.verdicts().stream().anyMatch(each -> each.check() == check && each.excuse() == null);
    }

    /** One random evening, played by the ideal service with a flaw or none. */
    static EveningDiary play(long seed, IdealService.Flaw flaw, List<Object> steps) {
        RandomEvenings script = new RandomEvenings(seed);
        EveningDiary diary = new EveningDiary();
        EveningPlayer.play(script.evening(), script, false, diary, flaw);
        if (steps != null) {
            steps.add(script.evening().start());
            steps.addAll(script.given());
        }
        return diary;
    }

    @Test
    void theIdealServicePassesAllFourChecks() {
        String show = System.getProperty("relay.diary.show");
        if (show != null) {
            for (String seed : show.split(",")) {
                List<Object> steps = new ArrayList<>();
                EveningDiary diary = play(Long.parseLong(seed), IdealService.Flaw.NONE, steps);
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
        int openRuns = 0;
        for (long seed = 1; seed <= seeds; seed++) {
            List<Diary.Verdict> verdicts;
            try {
                verdicts = play(seed, IdealService.Flaw.NONE, null).diary.verdicts();
            } catch (RuntimeException e) {
                broken.computeIfAbsent("CRASH " + e, key -> new ArrayList<>()).add(seed);
                continue;
            }
            java.util.Set<String> names = new java.util.TreeSet<>();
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
            openRuns += names.contains(Diary.OPEN_DIRECT_PLAY) ? 1 : 0;
            excusedRuns += names.stream().anyMatch(name -> !name.equals(Diary.OPEN_DIRECT_PLAY)) ? 1 : 0;
        }
        System.out.println("diary: " + seeds + " random evenings, " + excusedRuns + " with an excuse, " + openRuns
            + " with an open question " + excused);
        broken.forEach((what, at) -> System.out.println("diary red " + what + ": " + at.size() + " seeds "
            + at.subList(0, Math.min(at.size(), 12))));
        assertThat(broken).as("verdicts nothing excuses").isEmpty();
        assertThat(excusedRuns * 100.0 / seeds).as("per cent of runs with an excuse")
            .isLessThanOrEqualTo(5.0);
    }
}
