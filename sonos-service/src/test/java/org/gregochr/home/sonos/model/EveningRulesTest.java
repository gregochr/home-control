package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evenings;
import org.junit.jupiter.api.Test;

/** The acceptance evenings, heard against the model's rules alone. */
class EveningRulesTest {

    private static String heard(Evening evening, EveningPlayer.Outcome outcome) {
        boolean same = outcome.heard().equals(evening.heard())
            && (evening.restores() == Evening.ANY || outcome.restores() == evening.restores());
        return (same ? "same" : "DIFFERS") + " " + outcome.heard() + " restores " + outcome.restores()
            + " (evening " + evening.heard() + " " + evening.restores() + ") " + outcome.notes() + " "
            + outcome.ambiguous();
    }

    @Test
    void everyEveningIsHeardAsTheModelSays() {
        List<String> differs = new ArrayList<>();
        for (Evening evening : Evenings.all()) {
            String holding = heard(evening, EveningPlayer.play(evening, false));
            String giving = heard(evening, EveningPlayer.play(evening, true));
            System.out.println(evening.id() + " holding: " + holding);
            if (!giving.equals(holding)) {
                System.out.println(evening.id() + " giving:  " + giving);
            }
            if (!holding.startsWith("same")) {
                differs.add(evening.id());
            }
        }
        assertThat(differs).isEmpty();
    }
}
