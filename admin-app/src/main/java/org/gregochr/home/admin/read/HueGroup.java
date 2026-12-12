package org.gregochr.home.admin.read;

/**
 * One Hue room or zone as {@code GET /v1/state} reports it. Every field the service left out or sent as another type
 * is null (unknown), for this group only; {@code gone} is true only for a JSON {@code true}.
 *
 * @param kind {@code rooms} or {@code zones}
 * @param key the group's key
 * @param online whether commands to the group can work
 * @param gone whether the group was deleted
 * @param on whether any light of the group is on
 * @param brightness the group's brightness in percent
 * @param activeScene the key of the scene active in the group
 * @param desiredOn the on state a command is about to make it, or null
 * @param desiredBrightness the brightness a command is about to make it, or null
 * @param desiredScene the scene a command is about to recall, or null
 * @param desiredPresent whether any command's intent is held in {@code desired}
 * @param pendingCommandId the newest queued or running command, or null
 */
public record HueGroup(String kind, String key, Boolean online, boolean gone, Boolean on, Double brightness,
        String activeScene, Boolean desiredOn, Double desiredBrightness, String desiredScene,
        boolean desiredPresent, String pendingCommandId) {
}
