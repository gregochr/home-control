package org.gregochr.home.admin.view;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.admin.read.Checks;

/**
 * Writes the YAML the Discovery page offers to copy into {@code config.yaml}, by hand, never through a YAML library
 * and never by pasting text from a device into the structure of the document (STEP-8, 8b).
 *
 * <p><b>What can appear in the text.</b> Every part of the structure is a constant of this class or a value that
 * passed a check: a key is written only if {@link Checks#key} accepts it and an id only if
 * {@link Checks#id} accepts it (16 lower-case hex characters), and both are double-quoted or are plain
 * characters of those formats, so neither can hold a quote, a colon, a newline or a {@code #}. Anything else is left
 * out and counted, and the page says how many.
 *
 * <p><b>Where a device's name may appear.</b> A name is device-supplied text, and the services strip controls from it
 * but keep U+2028 and U+2029, which YAML reads as line breaks. So a name appears only in a trailing comment, and only
 * after {@link #name}: the allow-list. The allow-list is the letters and digits of any script, the space, and the
 * eight characters {@code - _ . , ( ) ' &}. Everything else is dropped: every control (category {@code Cc}), format
 * ({@code Cf}), line and paragraph separator ({@code Zl}, {@code Zp}), the other spaces, and every other symbol and
 * punctuation mark, {@code #}, {@code :} and the double quote among them. The result is cut to {@link #NAME_MAX}
 * characters, and a name with nothing left reads {@link #NO_NAME}.
 */
final class PinYaml {

    /** The longest name a comment holds, in characters. */
    static final int NAME_MAX = 60;

    /** What a comment says for a name that had nothing printable in it. */
    static final String NO_NAME = "(no printable name)";

    private static final String ALLOWED_PUNCTUATION = " -_.,()'&";
    private static final String INDENT = "  ";
    private static final String NOT_FOUND = "  # matched nothing when this page was read";
    private static final String CLASH = "  # not kept: its key or id is already pinned above";

    private PinYaml() {
    }

    /**
     * One resolved key and the id it is pinned to.
     *
     * @param key the key in use
     * @param id the device's hashed id
     * @param name the device's display name, or the empty text when there is none; only ever used in a comment
     */
    record Pin(String key, String id, String name) {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if a part is null
         */
        Pin {
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(name, "name");
        }
    }

    /**
     * What one kind of device, such as {@code rooms}, contributes to a service's block.
     *
     * @param kind the kind, a name of the service's own pins section
     * @param pins what is resolved, in order
     * @param unmatched the pins that match no device now (the device may be off), kept so a replaced block loses none
     * @param unkeyedIds the ids of what has no key, for a {@code choose_a_key} comment each
     */
    record Group(String kind, List<Pin> pins, List<Pin> unmatched, List<String> unkeyedIds) {

        /**
         * Checks and copies the parts.
         *
         * @throws NullPointerException if a part is null
         */
        Group {
            Objects.requireNonNull(kind, "kind");
            pins = List.copyOf(pins);
            unmatched = List.copyOf(unmatched);
            unkeyedIds = List.copyOf(unkeyedIds);
        }

        /**
         * A group with no unmatched pins.
         *
         * @param kind the kind
         * @param pins what is resolved
         * @param unkeyedIds the ids of what has no key
         */
        Group(String kind, List<Pin> pins, List<String> unkeyedIds) {
            this(kind, pins, List.of(), unkeyedIds);
        }
    }

    /**
     * A service's {@code pins:} block.
     *
     * @param text the YAML, ending in a newline
     * @param dropped how many entries were left out because a key or an id did not pass its check, or repeated one
     *     already written
     */
    record Block(String text, int dropped) {

        /**
         * Checks the text.
         *
         * @throws NullPointerException if the text is null
         */
        Block {
            Objects.requireNonNull(text, "text");
        }
    }

    /**
     * Cleans a device's name for a comment.
     *
     * @param raw the name as the catalogue gave it
     * @return the empty text for an empty name; {@link #NO_NAME} when nothing of it survives the allow-list;
     *     otherwise the allowed characters, cut to {@link #NAME_MAX} and trimmed
     */
    static String name(String raw) {
        if (raw.isEmpty()) {
            return "";
        }
        StringBuilder kept = new StringBuilder();
        int[] points = raw.codePoints().filter(PinYaml::allowed).limit(NAME_MAX).toArray();
        for (int point : points) {
            kept.appendCodePoint(point);
        }
        String cleaned = kept.toString().strip();
        return cleaned.isEmpty() ? NO_NAME : cleaned;
    }

    private static boolean allowed(int point) {
        return Character.isLetterOrDigit(point) || ALLOWED_PUNCTUATION.indexOf(point) >= 0;
    }

    /**
     * Writes the one-line pin of an entry.
     *
     * @param key its key
     * @param id its hashed id
     * @return {@code "key": "id"}, or the empty text if the key or the id does not pass its check; the key is quoted
     *     because YAML 1.1, which Spring reads, takes {@code on}, {@code yes}, {@code no} and {@code null} for a
     *     boolean or null, and each of them is a key the services accept
     */
    static String line(String key, String id) {
        return Checks.key(key) && Checks.id(id) ? "\"" + key + "\": \"" + id + "\"" : "";
    }

    /**
     * Writes the comment that stands where an entry with no key would be pinned.
     *
     * @param id its hashed id
     * @return {@code # choose_a_key: "id"}, or the empty text if the id does not pass its check
     */
    static String chooseLine(String id) {
        return Checks.id(id) ? "# choose_a_key: \"" + id + "\"" : "";
    }

    /**
     * Writes the line that makes a Sonos service follow one household.
     *
     * @param id the household's hashed id
     * @return {@code household: "id"}, or the empty text if the id does not pass its check
     */
    static String householdLine(String id) {
        return Checks.id(id) ? "household: \"" + id + "\"" : "";
    }

    /**
     * Writes a service's whole {@code pins:} block, ready to replace the old one under the service's own section: it
     * starts at the indentation it needs there. It pins every resolved key as it is now and keeps every pin that
     * matches nothing now (marked), so replacing the old block loses no pin. An entry with no key is a comment under
     * its kind, and a kind with nothing in it is written without a value, so a pin typed in under it is valid.
     *
     * @param groups the kinds, in the order to write them
     * @return the block and how many entries were left out
     */
    static Block block(List<Group> groups) {
        StringBuilder text = new StringBuilder(INDENT).append("pins:\n");
        int dropped = 0;
        for (Group group : groups) {
            List<String> lines = new ArrayList<>();
            Set<String> keys = new HashSet<>();
            Set<String> ids = new HashSet<>();
            for (Pin pin : group.pins()) {
                String line = line(pin.key(), pin.id());
                if (line.isEmpty() || !claim(keys, ids, pin)) {
                    dropped++;
                } else {
                    lines.add(withName(line, pin.name()));
                }
            }
            for (Pin pin : group.unmatched()) {
                String line = line(pin.key(), pin.id());
                if (line.isEmpty()) {
                    dropped++;
                } else if (claim(keys, ids, pin)) {
                    lines.add(line + NOT_FOUND);
                } else {
                    lines.add("# " + line + CLASH);
                }
            }
            for (String id : group.unkeyedIds()) {
                String comment = chooseLine(id);
                if (comment.isEmpty()) {
                    dropped++;
                } else {
                    lines.add(comment);
                }
            }
            text.append(INDENT).append(INDENT).append(group.kind()).append(":\n");
            lines.forEach(line -> text.append(INDENT).append(INDENT).append(INDENT).append(line).append('\n'));
        }
        return new Block(text.toString(), dropped);
    }

    /** Takes a key and an id for a pin, unless either is already taken in this kind (the services refuse both). */
    private static boolean claim(Set<String> keys, Set<String> ids, Pin pin) {
        if (keys.contains(pin.key()) || ids.contains(pin.id())) {
            return false;
        }
        keys.add(pin.key());
        ids.add(pin.id());
        return true;
    }

    private static String withName(String line, String rawName) {
        String name = name(rawName);
        return name.isEmpty() ? line : line + "  # " + name;
    }
}
