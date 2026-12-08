package org.gregochr.home.deck.events;

/**
 * A Hue room or zone, from its {@code reported} state and its {@code desired.lighting} family.
 *
 * @param online the bridge's online flag for the group, or null if unknown
 * @param gone true only when the service says the group left the bridge
 * @param reportedOn what the group reports as on
 * @param reportedBrightness the reported brightness in percent
 * @param reportedActiveScene the reported active scene's key
 * @param desiredOn the {@code on} of {@code desired.lighting}
 * @param desiredBrightness the {@code brightness} of {@code desired.lighting}
 * @param desiredActiveScene the {@code activeScene} of {@code desired.lighting}; null with
 *     {@code desiredLighting} true means "cleared"
 * @param desiredLighting whether {@code desired.lighting} is present at all
 */
public record HueGroupView(Boolean online, boolean gone, Boolean reportedOn, Double reportedBrightness,
        String reportedActiveScene, Boolean desiredOn, Double desiredBrightness, String desiredActiveScene,
        boolean desiredLighting) implements View {

    /** A group about which nothing is known: what a resource with no report decodes to. */
    public static final HueGroupView UNKNOWN = new HueGroupView(null, false, null, null, null, null, null, null,
        false);
}
