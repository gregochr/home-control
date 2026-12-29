package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evenings;
import org.junit.jupiter.api.Test;

/** The acceptance evenings, heard against the model's rules alone. */
class EveningRulesTest {

    /**
     * Evenings the model hears differently, reported to the coordinator and awaiting an answer. Where a named
     * ambiguity leaves both answers open, the one that holds back is what is compared.
     */
    private static final List<String> AWAITING =
        List.of("4a", "H2", "K2", "N", "P", "W8", "W9", "W10", "W14");

    private static String heard(Evening evening, EveningPlayer.Outcome outcome) {
        boolean same = outcome.heard().equals(evening.heard())
            && (evening.restores() == Evening.ANY || outcome.restores() == evening.restores());
        return (same ? "same" : "DIFFERS") + " " + outcome.heard() + " restores " + outcome.restores()
            + " (evening " + evening.heard() + " " + evening.restores() + ") " + outcome.notes() + " "
            + outcome.ambiguous();
    }

    @Test
    void theEveningsTheModelHearsDifferentlyAreThoseAwaitingAnAnswer() {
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
        assertThat(differs).containsExactlyElementsOf(AWAITING);
    }
}
