package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.evening.Evening.What;
import org.junit.jupiter.api.Test;

/**
 * Version 3, section 12: "any story, with any of its reports lost and a read in its place before the next event, gives
 * the same intent, the same debt and the same {@code whose} as with the report".
 */
class SeenAlikeTest {

    private static final long SEEDS = 400;
    /** The steps that a speaker reports, and whose report can be lost. */
    private static final Set<What> REPORTED = Set.of(What.APP_STOP, What.APP_PAUSE, What.DECK_PAUSE, What.GIVES_UP);

    /** What the ideal service holds of every room after each step: the intent, the debt and whose the stop was. */
    private static final class Held implements Watcher {
        private final List<String> after = new ArrayList<>();
        private Stage stage;

        @Override
        public void started(Stage started) {
            this.stage = started;
        }

        @Override
        public boolean readsInPlace() {
            return true;
        }

        @Override
        public void after(Step step) {
            StringBuilder held = new StringBuilder();
            for (Speaker speaker : stage.world.speakers) {
                Truth truth = stage.world.truth;
                Room room = truth.room(speaker.number);
                held.append(speaker.number).append(room.silenced ? " silenced " : " ").append(truth.why(room))
                    .append(truth.holdsDebt(speaker.number) ? " owed; " : "; ");
            }
            after.add(held.toString());
        }
    }

    @Test
    void aReportLostAndReadInItsPlaceChangesNothing() {
        List<String> differing = new ArrayList<>();
        int losses = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            RandomEvenings script = new RandomEvenings(seed);
            EveningPlayer.play(script.evening(), script, false, new Watcher() { }, IdealService.Flaw.NONE);
            List<Step> steps = script.given();
            List<String> told = held(script, steps, -1);
            for (int i = 0; i < steps.size(); i++) {
                // One the story had lost already stays so: a speaker out of reach tells nothing at all.
                if (REPORTED.contains(steps.get(i).what()) && !steps.get(i).reportLost()) {
                    losses++;
                    if (!held(script, steps, i).equals(told)) {
                        differing.add("seed " + seed + " step " + steps.get(i).second() + " " + steps.get(i).what());
                    }
                }
            }
        }
        System.out.println("seen alike: " + losses + " reports lost one at a time, " + differing.size()
            + " told otherwise " + differing.subList(0, Math.min(differing.size(), 8)));
        assertThat(losses).isGreaterThan(100);
        assertThat(differing).as("stories that a lost report changes").isEmpty();
    }

    /** The story as drawn, but that the report of step {@code lost}, if there is such a step, is lost. */
    private static List<String> held(RandomEvenings script, List<Step> steps, int lost) {
        List<Step> told = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            told.add(new Step(step.second(), step.room(), step.what(), step.arg(), step.reportLost() || i == lost,
                Anchor.AT_SECOND));
        }
        Held held = new Held();
        EveningPlayer.Script written = (second, stage) -> told.stream().filter(step -> step.second() == second)
            .toList();
        EveningPlayer.play(script.evening(), written, false, held, IdealService.Flaw.NONE);
        return held.after;
    }
}
