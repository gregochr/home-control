package org.gregochr.home.hue.catalogue;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A room's or zone's lighting as one value: the {@code lighting} family's value in {@code desired}, and what the
 * projection reads out of {@link GroupState}. It uses the reported field names (PLAN 3.4); a field nobody set is
 * left out of the JSON. Mirek is the approximate mean the group reports, or the one a command asked for; it is never
 * part of settle matching (STEP-9 2.6, D23).
 *
 * <p>The {@code all-off} family's value on {@code bridge/home} is a {@code Lighting} with only {@code on} set.
 *
 * @param on whether the lights are on, or null if unknown
 * @param brightness the brightness in percent with two decimals, or null if unknown
 * @param mirek the colour temperature in mirek, or null if unknown
 * @param activeScene the key of the scene that is active, or null for none
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Lighting(Boolean on, Double brightness, Integer mirek, String activeScene) {

    /** Nothing known: what a missing {@code before} counts as. */
    public static final Lighting EMPTY = new Lighting(null, null, null, null);

    /**
     * Returns a value with only {@code on} set.
     *
     * @param on whether the lights are on
     * @return the value
     */
    public static Lighting ofOn(boolean on) {
        return new Lighting(on, null, null, null);
    }

    /**
     * Reads a value handed over by the platform, which is null when nothing is known.
     *
     * @param value a {@code Lighting}, or null
     * @return the value, {@link #EMPTY} for null or anything else
     */
    public static Lighting from(Object value) {
        return value instanceof Lighting lighting ? lighting : EMPTY;
    }
}
