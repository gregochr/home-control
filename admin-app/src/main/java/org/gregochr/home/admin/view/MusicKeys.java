package org.gregochr.home.admin.view;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;

import org.gregochr.home.admin.read.Checks;

/**
 * Suggests the key of a new entry from its name: a key the services accept (a lower-case letter, then up to 31
 * lower-case letters, digits or underscores) that is not already taken.
 */
final class MusicKeys {

    private static final int MAX_LENGTH = 32;

    private MusicKeys() {
    }

    /**
     * Suggests a key, and takes it.
     *
     * @param name the name, which may be empty or hold nothing a key can
     * @param type what the item is, the key of last resort
     * @param taken the keys in use, to which the suggestion is added
     * @return the key
     */
    static String suggest(String name, String type, Set<String> taken) {
        String base = slug(name);
        if (!base.isEmpty() && !Character.isLetter(base.charAt(0))) {
            base = slug(type) + "_" + base;
        }
        if (!Checks.key(cut(base, MAX_LENGTH))) {
            base = slug(type);
        }
        if (!Checks.key(cut(base, MAX_LENGTH))) {
            base = "item";
        }
        String key = cut(base, MAX_LENGTH);
        for (int n = 2; !taken.add(key); n++) {
            String suffix = "_" + n;
            key = cut(base, MAX_LENGTH - suffix.length()) + suffix;
        }
        return key;
    }

    /** The lower-case letters and digits of a text, without accents, each run of anything else one underscore. */
    private static String slug(String text) {
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
            .toLowerCase(Locale.ROOT);
        String words = plain.replaceAll("[^a-z0-9]+", " ").strip();
        return words.replace(' ', '_');
    }

    private static String cut(String key, int length) {
        String cut = key.length() > length ? key.substring(0, length) : key;
        return cut.endsWith("_") ? cut.substring(0, cut.length() - 1) : cut;
    }
}
