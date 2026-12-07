package org.gregochr.home.platform.core.naming;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * Derives a resource key from a device's name (STEP-3, "Keys and pins"): Unicode NFKD and no combining marks,
 * lower case, each run of characters outside {@code [a-z0-9]} becomes one underscore, and a leading or trailing
 * underscore is stripped. A name that gives nothing, starts with a digit or is over 32 characters has no key.
 */
public final class KeyDerivation {

    private static final Pattern COMBINING_MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern OTHER = Pattern.compile("[^a-z0-9]+");
    private static final Pattern EDGE_UNDERSCORES = Pattern.compile("(?:^_+)|(?:_+$)");

    private KeyDerivation() {
    }

    /**
     * Derives a key.
     *
     * @param name the device's name, possibly null
     * @return the key, or empty if the name has none
     */
    public static Optional<String> derive(String name) {
        if (name == null) {
            return Optional.empty();
        }
        String plain = COMBINING_MARKS.matcher(Normalizer.normalize(name, Normalizer.Form.NFKD)).replaceAll("");
        String lower = plain.toLowerCase(Locale.ROOT);
        String key = EDGE_UNDERSCORES.matcher(OTHER.matcher(lower).replaceAll("_")).replaceAll("");
        return ResourceKey.isValid(key) ? Optional.of(key) : Optional.empty();
    }
}
