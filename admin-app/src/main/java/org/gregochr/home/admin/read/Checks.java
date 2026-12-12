package org.gregochr.home.admin.read;

import java.util.regex.Pattern;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * The two checks a value from the wire must pass before the app writes it into configuration text: a key is one a
 * service accepts, and an id is the form the services hash to (16 lower-case hex characters). The readers apply them
 * once, so the records of {@code read} hold only values that passed, and {@code view} takes the same two checks from
 * here, because it may use {@code read} and nothing of the platform's naming package (STEP-8, "Module layout").
 *
 * <p>The id form is written out here and not borrowed from {@code DeviceIds}, whose package {@code read} may not use;
 * {@code ChecksTest} fails if the two ever disagree.
 */
public final class Checks {

    private static final Pattern ID = Pattern.compile("[0-9a-f]{16}");

    private Checks() {
    }

    /**
     * Says whether a key is one the services accept (they refuse every other pin).
     *
     * @param key the text; null is not a key
     * @return true if it is
     */
    public static boolean key(String key) {
        return ResourceKey.isValid(key);
    }

    /**
     * Says whether an id is a well-formed hashed id.
     *
     * @param id the text; null is not an id
     * @return true if it is
     */
    public static boolean id(String id) {
        return id != null && ID.matcher(id).matches();
    }
}
