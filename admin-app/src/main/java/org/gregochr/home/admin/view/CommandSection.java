package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;

/**
 * One service's part of the Commands page: its pending resources and its outcomes, in the service's own order.
 *
 * @param secId the heading's id
 * @param secTitle the service's name
 * @param secNote what the list is: how many, and which window of the service's record
 * @param secPending the resources with a command in flight
 * @param secRows the outcomes
 */
public record CommandSection(String secId, String secTitle, String secNote, List<PendingRow> secPending,
        List<CommandRow> secRows) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public CommandSection {
        Objects.requireNonNull(secId, "secId");
        Objects.requireNonNull(secTitle, "secTitle");
        Objects.requireNonNull(secNote, "secNote");
        secPending = List.copyOf(secPending);
        secRows = List.copyOf(secRows);
    }

    /**
     * Says whether there is a pending table to show.
     *
     * @return true when a resource has a command in flight
     */
    public boolean secHasPending() {
        return !secPending.isEmpty();
    }

    /**
     * Says whether there is an outcomes table to show.
     *
     * @return true when there is an outcome
     */
    public boolean secHasRows() {
        return !secRows.isEmpty();
    }
}
