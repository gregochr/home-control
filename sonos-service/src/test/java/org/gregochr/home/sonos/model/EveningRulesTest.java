package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evenings;
import org.junit.jupiter.api.Test;

/** The acceptance evenings, heard against the model's rules alone. */
class EveningRulesTest {

    /**
     * Evenings whose data still expects music that version 3 does not give; {@link ModelEveningsTest} keeps them with
     * what the text says. Each leaves this set when its data is made exact.
     */
    private static final Set<String> SUPERSEDED = Set.of("H2", "M2");

    private static boolean same(Evening evening, EveningPlayer.Outcome outcome) {
        return outcome.heard().equals(evening.heard())
            && (evening.restores() == Evening.ANY || outcome.restores() == evening.restores());
    }

    @Test
    void everyEveningIsHeardAsTheModelSays() {
        List<Evening> evenings = Evenings.all();
        List<String> differs = new ArrayList<>();
        List<String> how = new ArrayList<>();
        for (Evening evening : evenings) {
            EveningPlayer.Outcome holding = EveningPlayer.play(evening, false);
            if (!same(evening, holding)) {
                differs.add(evening.id());
                how.add(evening.id() + ": heard " + holding.heard() + " restores " + holding.restores()
                    + ", evening says " + evening.heard() + " " + evening.restores() + " " + holding.notes() + " "
                    + holding.ambiguous() + "; giving where either is allowed: "
                    + EveningPlayer.play(evening, true).heard());
            }
        }

        assertThat(evenings).hasSize(79);
        assertThat(differs).as(String.join("\n", how)).containsExactlyInAnyOrderElementsOf(SUPERSEDED);
    }
}
