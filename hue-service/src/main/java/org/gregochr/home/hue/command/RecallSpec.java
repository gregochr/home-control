package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Recalls a scene. It is queued on the scene's group, and it replaces that group's lighting wholesale, so it covers
 * earlier {@code on}, {@code light}, brightness steps, recalls and a ramp that is still queued (but not a toggle,
 * which reads state, nor an {@code off}). It is a different bridge call from a {@code grouped_light} PUT and never
 * combines with one, so a {@code light} queued after a recall runs after it.
 *
 * @param scene the scene's key, looked up again when the command runs
 * @param mode how to recall it
 * @param brightness the brightness to recall it at in percent, or null for the scene's own
 * @param transitionMs the fade in milliseconds, or null for none
 */
public record RecallSpec(ResourceKey scene, RecallMode mode, Double brightness, Integer transitionMs)
        implements HueSpec {

    @Override
    public String name() {
        return "recall";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return earlier instanceof OnSpec || earlier instanceof LightSpec || earlier instanceof RecallSpec
            || earlier instanceof RestoreSpec || earlier instanceof RampSpec
            || earlier instanceof BrightnessStepSpec;
    }

    @Override
    public Optional<Duration> settleTimeout() {
        return HueSpec.settleAfter(transitionMs);
    }

    @Override
    public Object desired(Object before) {
        return new Lighting(true, null, null, scene.value());
    }
}
