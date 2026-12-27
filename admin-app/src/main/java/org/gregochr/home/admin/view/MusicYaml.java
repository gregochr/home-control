package org.gregochr.home.admin.view;

/**
 * Writes the lines the Music page offers to copy into {@code music.yaml}, by hand. Everything that came from a service
 * or from Apple is a double-quoted YAML scalar with every character that could end it, or that YAML does not print,
 * escaped, so a name with quotes, colons, {@code #}, line breaks or a word such as {@code yes} or {@code null} reads
 * back as exactly that text. The key is quoted too, since YAML takes {@code null} and {@code on} as other than text.
 */
final class MusicYaml {

    /** What a name line says for a share link, which has no name: the owner gives it one. */
    static final String NAME_COMMENT = "  # give it a name between the quotes";

    private static final String INDENT = "  ";
    private static final String FIELD = "    ";

    private MusicYaml() {
    }

    /**
     * The entry as it goes under {@code entries:}, indented as it must be there.
     *
     * @param key the key
     * @param name the name, or empty to leave the owner to write it
     * @param provider the item's provider
     * @param type the item's type
     * @param id the item's id
     * @return the lines, each ending in a newline
     */
    static String entry(String key, String name, String provider, String type, String id) {
        return INDENT + quote(key) + ":\n"
            + FIELD + "name: " + quote(name) + (name.isEmpty() ? NAME_COMMENT : "") + "\n"
            + FIELD + "item: {provider: " + quote(provider) + ", type: " + quote(type) + ", id: " + quote(id) + "}\n";
    }

    /**
     * A YAML double-quoted scalar.
     *
     * @param text the text
     * @return the text in quotes, escaped
     */
    static String quote(String text) {
        StringBuilder quoted = new StringBuilder("\"");
        text.codePoints().forEach(point -> escape(quoted, point));
        return quoted.append('"').toString();
    }

    private static void escape(StringBuilder to, int point) {
        if (point == '"' || point == '\\') {
            to.append('\\').appendCodePoint(point);
        } else if (printable(point)) {
            to.appendCodePoint(point);
        } else {
            // Everything unprintable is in the first plane, so four digits always hold it.
            to.append(String.format("\\u%04X", point));
        }
    }

    /**
     * Whether YAML 1.1 prints the character as itself inside quotes. Not the controls (a tab or a line break among
     * them), the separators U+0085, U+2028 and U+2029 that it reads as line breaks, the byte order mark, a surrogate
     * with no pair, or the two non-characters.
     */
    private static boolean printable(int point) {
        boolean plain = point >= ' ' && point <= '~' || point >= 0xA0 && point <= 0xD7FF
            || point >= 0xE000 && point <= 0xFFFD || point > 0xFFFF;
        return plain && point != 0x2028 && point != 0x2029 && point != 0xFEFF;
    }
}
