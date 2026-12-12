package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;

/**
 * One service's health card.
 *
 * @param cardName the service's name
 * @param cardTone the CSS class suffix of the status pill's colour
 * @param cardStatus what its {@code /actuator/health} said, in words
 * @param cardFacts what its status resource says
 */
public record HealthCard(String cardName, String cardTone, String cardStatus, List<Fact> cardFacts) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public HealthCard {
        Objects.requireNonNull(cardName, "cardName");
        Objects.requireNonNull(cardTone, "cardTone");
        Objects.requireNonNull(cardStatus, "cardStatus");
        cardFacts = List.copyOf(cardFacts);
    }
}
