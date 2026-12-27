package org.gregochr.home.sonos.upnp;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * The now-playing text that some stations (some of the BBC's) send as a list of fields instead of a line, such as
 * {@code XX|TYPE=SNG|TITLE Song|ARTIST Band|ALBUM}. A field is its name, then a space and its value, and fields are
 * separated by {@code |}. Only a text with a field that is exactly {@code TYPE=SNG}, and a {@code TITLE} or an
 * {@code ARTIST} field, is read this way; any other text is an ordinary line.
 *
 * @param title the song's title, or null
 * @param artist the artist, or null
 * @param album the album, or null
 */
record StreamFields(String title, String artist, String album) {

    private static final String SONG = "TYPE=SNG";
    private static final String TITLE_FIELD = "TITLE";
    private static final String ARTIST_FIELD = "ARTIST";
    private static final String ALBUM_FIELD = "ALBUM";

    /**
     * Reads a now-playing text as fields.
     *
     * @param text the text as the station sent it, before it is cut to any length
     * @param clean cleans one value, answering null for nothing
     * @return the values, or empty if the text is not in this form
     */
    static Optional<StreamFields> read(String text, UnaryOperator<String> clean) {
        List<String> fields = Arrays.asList(text.split("\\|", -1));
        if (!fields.contains(SONG)
            || fields.stream().noneMatch(field -> is(field, TITLE_FIELD) || is(field, ARTIST_FIELD))) {
            return Optional.empty();
        }
        return Optional.of(new StreamFields(value(fields, TITLE_FIELD, clean), value(fields, ARTIST_FIELD, clean),
            value(fields, ALBUM_FIELD, clean)));
    }

    private static boolean is(String field, String name) {
        return field.equals(name) || field.startsWith(name + " ");
    }

    /** The first field of the name that says something. */
    private static String value(List<String> fields, String name, UnaryOperator<String> clean) {
        return fields.stream().filter(field -> is(field, name))
            .map(field -> clean.apply(field.substring(name.length()).strip()))
            .filter(Objects::nonNull).findFirst().orElse(null);
    }
}
