package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * A resource with a command queued or running, whose outcome is not in the list yet.
 *
 * @param pendResource the resource path, such as {@code rooms/lounge}
 * @param pendCommand the command's id; a link to its detail panel
 */
public record PendingRow(String pendResource, Cell pendCommand) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public PendingRow {
        Objects.requireNonNull(pendResource, "pendResource");
        Objects.requireNonNull(pendCommand, "pendCommand");
    }
}
