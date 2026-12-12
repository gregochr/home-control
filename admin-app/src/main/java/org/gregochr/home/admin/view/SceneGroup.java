package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;

/**
 * The scenes of one Hue room or zone.
 *
 * @param groupName the room's or zone's display name, or {@code No room or zone} for scenes that name none
 * @param groupKind {@code room}, {@code zone} or empty
 * @param groupHasKind whether the kind is shown
 * @param groupScenes the group's scenes, by name
 */
public record SceneGroup(String groupName, String groupKind, boolean groupHasKind, List<SceneRow> groupScenes) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public SceneGroup {
        Objects.requireNonNull(groupName, "groupName");
        Objects.requireNonNull(groupKind, "groupKind");
        groupScenes = List.copyOf(groupScenes);
    }
}
