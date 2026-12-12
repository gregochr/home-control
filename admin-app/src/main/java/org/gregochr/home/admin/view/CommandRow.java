package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One outcome in a service's list, every column as text exactly as the service gave it.
 *
 * @param rowTime the service's {@code finishedAt} text, unparsed, or {@code -}
 * @param rowClient the client that sent the command; a link that filters by it when it is a valid client
 * @param rowResource the resource the command was for; a link that filters by it when it is a valid path
 * @param rowCommand the command's name
 * @param rowStatus the status as given
 * @param rowTone the CSS class suffix of the status's colour
 * @param rowProblem the problem's type and reason, or empty
 * @param rowDetail a link to the command's detail panel, or plain text when its id is not valid
 */
public record CommandRow(String rowTime, Cell rowClient, Cell rowResource, String rowCommand, String rowStatus,
        String rowTone, String rowProblem, Cell rowDetail) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public CommandRow {
        Objects.requireNonNull(rowTime, "rowTime");
        Objects.requireNonNull(rowClient, "rowClient");
        Objects.requireNonNull(rowResource, "rowResource");
        Objects.requireNonNull(rowCommand, "rowCommand");
        Objects.requireNonNull(rowStatus, "rowStatus");
        Objects.requireNonNull(rowTone, "rowTone");
        Objects.requireNonNull(rowProblem, "rowProblem");
        Objects.requireNonNull(rowDetail, "rowDetail");
    }
}
