package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * A partial update of a room or zone: any of {@code on}, {@code brightness} and {@code mirek}, sent in one bridge
 * call. It sets only the fields it names, so it covers only earlier {@code light} commands whose fields it
 * includes, and, when it sets the brightness, earlier brightness steps. It never covers a scene recall: brightness
 * after a scene runs after the scene, so its colours stay.
 *
 * <p>It combines with an adjacent queued {@code light} or {@code on}; the later command's fields win, and so does
 * its transition (absent if it gave none). {@code on} is only ever null or true: a {@code light} that says
 * {@code on: false} is an {@link OffSpec}.
 *
 * @param on true to turn the lights on, or null to leave it
 * @param brightness the brightness in percent, 0 &lt; b &le; 100 with two decimals, or null
 * @param mirek the colour temperature, or null
 * @param transitionMs the fade in milliseconds, or null for none
 */
public record LightSpec(Boolean on, Double brightness, Integer mirek, Integer transitionMs) implements HueSpec {

    /**
     * Checks that {@code on} is not false.
     *
     * @throws IllegalArgumentException if {@code on} is false, which is an {@link OffSpec}
     */
    public LightSpec {
        if (Boolean.FALSE.equals(on)) {
            throw new IllegalArgumentException("A light command is never on:false; that is an off command");
        }
    }

    @Override
    public String name() {
        return "light";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        if (earlier instanceof BrightnessStepSpec) {
            return brightness != null;
        }
        return earlier instanceof LightSpec before
            && (before.on == null || on != null)
            && (before.brightness == null || brightness != null)
            && (before.mirek == null || mirek != null);
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        if (earlierAdjacent instanceof LightSpec before) {
            return Optional.of(new Combination.Merged(new LightSpec(on != null ? on : before.on,
                brightness != null ? brightness : before.brightness, mirek != null ? mirek : before.mirek,
                transitionMs)));
        }
        if (earlierAdjacent instanceof OnSpec) {
            return Optional.of(new Combination.Merged(new LightSpec(true, brightness, mirek, transitionMs)));
        }
        return Optional.empty();
    }

    /**
     * {@inheritDoc}
     *
     * <p>The fields this command sets are merged into {@code before}, and {@code on} becomes true if brightness or
     * mirek is set. {@code activeScene} is dropped: after a manual change no scene is active. The mirek is what
     * was asked for; the reported one is an approximate mean, so it is never matched when {@code desired} settles.
     */
    @Override
    public Optional<Duration> settleTimeout() {
        return HueSpec.settleAfter(transitionMs);
    }

    @Override
    public Object desired(Object before) {
        Lighting was = Lighting.from(before);
        Boolean nowOn = on != null ? on : brightness != null || mirek != null ? Boolean.TRUE : was.on();
        return new Lighting(nowOn, brightness != null ? brightness : was.brightness(),
            mirek != null ? mirek : was.mirek(), null);
    }
}
