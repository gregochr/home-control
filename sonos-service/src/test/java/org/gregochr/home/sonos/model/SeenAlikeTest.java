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
 * the same intent, the same debt and the same {@code whose} as with the report"; "not asked of a story with a music
 * press in that stretch" (since the room was last known to be moving), "and those are counted".
 */
class SeenAlikeTest {

    private static final long SEEDS = 400;
    /** The steps that a speaker reports, and whose report can be lost. */
    private static final Set<What> REPORTED = Set.of(What.APP_STOP, What.APP_PAUSE, What.DECK_PAUSE, What.GIVES_UP);

    /** What the ideal service holds of every room after each step: the intent, the debt and whose the stop was. */
    private static final class Held implements Watcher {
        private final List<String> after = new ArrayList<>();
        private final Step dropped;
        private boolean pressed;
        private Stage stage;

        Held(Step dropped) {
            this.dropped = dropped;
        }

        @Override
        public void started(Stage started) {
            this.stage = started;
        }

        @Override
        public boolean readsInPlace() {
            return true;
        }

        @Override
        public void before(Step step) {
            if (step == dropped) {
                pressed = stage.world.truth.room(step.room()).pressesSinceMoving > 0;
            }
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
        int pressed = 0;
        for (long seed = 1; seed <= SEEDS; seed++) {
            RandomEvenings script = new RandomEvenings(seed);
            EveningPlayer.play(script.evening(), script, false, new Watcher() { }, IdealService.Flaw.NONE);
            List<Step> steps = script.given();
            List<String> told = held(script, steps, -1).after;
            for (int i = 0; i < steps.size(); i++) {
                // One the story had lost already stays so: a speaker out of reach tells nothing at all.
                if (REPORTED.contains(steps.get(i).what()) && !steps.get(i).reportLost()) {
                    Held held = held(script, steps, i);
                    if (held.pressed) {
                        pressed++;
                        continue;
                    }
                    losses++;
                    if (!held.after.equals(told)) {
                        differing.add("seed " + seed + " step " + steps.get(i).second() + " " + steps.get(i).what());
                    }
                }
            }
        }
        System.out.println("seen alike: " + losses + " reports lost one at a time, " + differing.size()
            + " told otherwise, " + pressed + " left out for a music press since the room was moving "
            + differing.subList(0, Math.min(differing.size(), 8)));
        assertThat(losses).isGreaterThan(100);
        // Left out by the rule, and counted: a jump would leave the property asking very little.
        assertThat(pressed).isLessThan(losses / 4);
        assertThat(differing).as("stories that a lost report changes").isEmpty();
    }

    /** The story as drawn, but that the report of step {@code lost}, if there is such a step, is lost. */
    private static Held held(RandomEvenings script, List<Step> steps, int lost) {
        List<Step> told = new ArrayList<>();
        for (int i = 0; i < steps.size(); i++) {
            Step step = steps.get(i);
            told.add(new Step(step.second(), step.room(), step.what(), step.arg(), step.reportLost() || i == lost,
                Anchor.AT_SECOND));
        }
        Held held = new Held(lost < 0 ? null : told.get(lost));
        EveningPlayer.Script written = (second, stage) -> told.stream().filter(step -> step.second() == second)
            .toList();
        EveningPlayer.play(script.evening(), written, false, held, IdealService.Flaw.NONE);
        return held;
    }
}
