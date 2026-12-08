package org.gregochr.home.hue.catalogue;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.hue.bridge.Light;

import tools.jackson.databind.JsonNode;

/**
 * What a snapshot keeps of one light (PLAN 6.6): whether it was on, and, if it can, its brightness, its colour as
 * mirek or xy, its gradient and its effect. Everything the light lacks is null. The gradient's read-only fields are
 * never kept, so they can never be written back.
 *
 * @param on whether the light was on
 * @param brightness the brightness in percent, or null if the light has no dimming
 * @param colour its colour, or null if it had none
 * @param gradientPoints the gradient's colour points as xy colours, or null if it had no gradient
 * @param gradientMode the gradient's mode, or null
 * @param effect the effect that was running ({@code no_effect} for none), or null if the light has no effects
 */
public record LightSnapshot(boolean on, Double brightness, Colour colour, List<Xy> gradientPoints,
        String gradientMode, String effect) {

    /** The effect that means none. */
    public static final String NO_EFFECT = "no_effect";

    /** A light's colour: its colour temperature, or its xy colour while it shows a colour. */
    public sealed interface Colour {
    }

    /**
     * A colour temperature.
     *
     * @param mirek the colour temperature
     */
    public record Mirek(int mirek) implements Colour {
    }

    /**
     * A CIE xy colour.
     *
     * @param x the x coordinate
     * @param y the y coordinate
     */
    public record Xy(double x, double y) implements Colour {
    }

    /**
     * Copies the gradient's points.
     *
     * @param on whether the light was on
     * @param brightness the brightness, or null
     * @param colour its colour, or null
     * @param gradientPoints the gradient's points, or null
     * @param gradientMode the gradient's mode, or null
     * @param effect the running effect, or null if the light has no effects
     */
    public LightSnapshot {
        gradientPoints = gradientPoints == null ? null : List.copyOf(gradientPoints);
    }

    /**
     * Captures a light as the bridge reports it now. A light that does not say whether it is on cannot be put back
     * (a missing {@code on} is not "off"), so it is not captured.
     *
     * @param light the light
     * @return what a restore needs to put it back, or empty if the light's on state could not be read
     */
    public static Optional<LightSnapshot> of(Light light) {
        if (light.on() == null || light.on().on() == null) {
            return Optional.empty();
        }
        boolean on = light.on().on();
        Double brightness = light.dimming() == null ? null : light.dimming().brightness();
        List<Xy> points = light.gradient() == null ? List.of() : points(light.gradient().points());
        boolean gradient = !points.isEmpty();
        return Optional.of(new LightSnapshot(on, brightness, colour(light), gradient ? points : null,
            gradient ? light.gradient().mode() : null, effect(light)));
    }

    /** Only the xy of each point is kept, so nothing else the bridge sent for a point can be written back. */
    private static List<Xy> points(List<JsonNode> read) {
        return read.stream().map(point -> point.path("color").path("xy"))
            .filter(xy -> xy.path("x").isNumber() && xy.path("y").isNumber())
            .map(xy -> new Xy(xy.path("x").doubleValue(), xy.path("y").doubleValue())).toList();
    }

    /**
     * Tells whether the light can fade: it has dimming, and so a brightness to fade to.
     *
     * @return true if it can
     */
    public boolean dimmable() {
        return brightness != null;
    }

    private static Colour colour(Light light) {
        if (light.colorTemperature() != null && light.colorTemperature().mirekValid()
            && light.colorTemperature().mirek() != null) {
            return new Mirek(light.colorTemperature().mirek());
        }
        if (light.color() != null && light.color().xy() != null) {
            return new Xy(light.color().xy().x(), light.color().xy().y());
        }
        return null;
    }

    private static String effect(Light light) {
        if (light.effects() == null) {
            return null;
        }
        return light.effects().status() == null ? NO_EFFECT : light.effects().status();
    }
}
