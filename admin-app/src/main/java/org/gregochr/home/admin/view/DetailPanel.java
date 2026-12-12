package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;

/**
 * The detail panel of one command.
 *
 * @param detTitle the panel's heading
 * @param detMessage why there is nothing to show, or empty when there is
 * @param detFacts what is known of the command, in reading order; empty when there is nothing to show
 * @param detCloseHref the address of the page without the panel, without its leading slash
 */
public record DetailPanel(String detTitle, String detMessage, List<Fact> detFacts, String detCloseHref) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public DetailPanel {
        Objects.requireNonNull(detTitle, "detTitle");
        Objects.requireNonNull(detMessage, "detMessage");
        detFacts = List.copyOf(detFacts);
        Objects.requireNonNull(detCloseHref, "detCloseHref");
    }
}
