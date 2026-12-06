package org.gregochr.home.hue.bridge;

import java.util.List;

/**
 * A light's {@code effects}. The read-only {@code status_values} is not kept.
 *
 * @param status the running effect, or {@code no_effect}
 * @param effectValues the effects the light supports
 */
public record Effects(String status, List<String> effectValues) {

    /**
     * Copies the values.
     *
     * @param status the running effect
     * @param effectValues the supported effects
     */
    public Effects {
        effectValues = Copies.list(effectValues);
    }
}
