package org.gregochr.home.hue.catalogue;

import java.util.Objects;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.FamilyProjection;

/**
 * How hue-service reads its two command families out of a resource's reported state (STEP-3, "Reported state and
 * the {@code FamilyProjection}"), and when a report counts as the settled result of a command.
 *
 * <p>Both methods are pure and answer the same for equal arguments, as the platform requires.
 */
public final class HueFamilyProjection implements FamilyProjection {

    /** Lighting on a room or zone: on, off, toggle, light, scene recall and brightness steps. */
    public static final CommandFamily LIGHTING = CommandFamily.of("lighting");
    /** All-off on {@code bridge/home}. */
    public static final CommandFamily ALL_OFF = CommandFamily.of("all-off");

    /** How far a reported brightness may be from the one asked for, in percent, and still settle it. */
    static final double BRIGHTNESS_TOLERANCE = 0.5;

    @Override
    public Object reported(Object reportedState, CommandFamily family) {
        if (LIGHTING.equals(family) && reportedState instanceof GroupState group) {
            return new Lighting(group.on(), group.brightness(), group.mirek(), group.activeScene());
        }
        if (ALL_OFF.equals(family) && reportedState instanceof HomeState home && home.on() != null) {
            return Lighting.ofOn(home.on());
        }
        return null;
    }

    /**
     * {@inheritDoc}
     *
     * <p>{@code on} must match exactly; {@code brightness}, when the command set it, must be within half a percent;
     * {@code mirek} is ignored, because a light clamps a requested mirek to its own range and the reported one is a
     * mean (STEP-9 2.6, D23); {@code activeScene} is ignored, because the bridge may report a scene as
     * {@code static} or as no scene after an adjustment. A value that sets neither {@code on} nor
     * {@code brightness} never settles by report: its settle timeout ends it.
     */
    @Override
    public boolean settledBy(CommandFamily family, Object settling, Object reported) {
        if (!(reported instanceof Lighting got)) {
            return false;
        }
        Lighting want = Lighting.from(settling);
        if (want.on() == null && want.brightness() == null) {
            return false;
        }
        boolean onMatches = want.on() == null || Objects.equals(want.on(), got.on());
        boolean brightnessMatches = want.brightness() == null
            || got.brightness() != null && Math.abs(want.brightness() - got.brightness()) <= BRIGHTNESS_TOLERANCE;
        return onMatches && brightnessMatches;
    }
}
