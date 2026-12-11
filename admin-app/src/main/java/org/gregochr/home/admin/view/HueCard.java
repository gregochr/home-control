package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One Hue room or zone's card.
 *
 * @param hueName the group's display name
 * @param hueLetter the tile's letter
 * @param hueKind {@code room} or {@code zone}
 * @param huePath the group's API path, such as {@code /v1/rooms/<key>}
 * @param huePillText the status in words
 * @param huePillTone the CSS class suffix of the status colour
 * @param hueOnText {@code On}, {@code Off} or {@code Unknown}
 * @param hueHasBrightness whether the brightness is known
 * @param hueBrightness the brightness for the meter, 0 to 100
 * @param hueBrightnessText the brightness in words, such as {@code 60 % -> 35 %}
 * @param hueHasScene whether a scene is active
 * @param hueScene the active scene's name
 * @param hueHasActivity whether a command is pending or settling
 * @param hueActivity {@code pending} or {@code settling}
 */
public record HueCard(String hueName, String hueLetter, String hueKind, String huePath, String huePillText,
        String huePillTone, String hueOnText, boolean hueHasBrightness, int hueBrightness,
        String hueBrightnessText, boolean hueHasScene, String hueScene, boolean hueHasActivity,
        String hueActivity) {

    /**
     * Checks the text parts.
     *
     * @throws NullPointerException if a text is null
     */
    public HueCard {
        Objects.requireNonNull(hueName, "hueName");
        Objects.requireNonNull(hueLetter, "hueLetter");
        Objects.requireNonNull(hueKind, "hueKind");
        Objects.requireNonNull(huePath, "huePath");
        Objects.requireNonNull(huePillText, "huePillText");
        Objects.requireNonNull(huePillTone, "huePillTone");
        Objects.requireNonNull(hueOnText, "hueOnText");
        Objects.requireNonNull(hueBrightnessText, "hueBrightnessText");
        Objects.requireNonNull(hueScene, "hueScene");
        Objects.requireNonNull(hueActivity, "hueActivity");
    }
}
