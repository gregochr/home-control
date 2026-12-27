package org.gregochr.home.platform.core.media;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * What a music service's share link points to (docs/STEP-12.md section 3, ADR-0040). The link is only read, never
 * fetched. The id is as the link has it and is not yet checked: see {@link MusicItem#isId}.
 *
 * @param provider the music service
 * @param type what kind of thing the link is to
 * @param id the id in the link
 */
public record ShareLink(MusicItem.Provider provider, MusicItem.Type type, String id) {

    /** The longest link that is read. */
    public static final int MAX_LENGTH = 2_048;

    private static final String HOST = "music.apple.com";
    private static final int PATH_PARTS = 5;
    private static final int KIND_PART = 2;
    private static final int ID_PART = 4;
    private static final String SONG_PARAMETER = "i";

    /**
     * Reads an {@code https://music.apple.com} link, {@code /<country>/<kind>/<name>/<id>}, to a playlist, an album or
     * a song; an album link with {@code i} is to that song. The country and the name are not used.
     *
     * @param link the text of the link
     * @return what it points to, or empty if it is not such a link
     */
    public static Optional<ShareLink> parse(String link) {
        if (link.length() > MAX_LENGTH) {
            return Optional.empty();
        }
        Optional<URI> uri = uri(link).filter(ShareLink::isAppleMusic);
        if (uri.isEmpty()) {
            return Optional.empty();
        }
        String[] parts = uri.get().getRawPath().split("/", -1);
        if (parts.length != PATH_PARTS || Stream.of(parts).skip(1).anyMatch(String::isEmpty)) {
            return Optional.empty();
        }
        List<String> songs = songs(uri.get().getRawQuery());
        return songs.size() > 1 ? Optional.empty() : item(parts[KIND_PART], parts[ID_PART], songs);
    }

    private static Optional<ShareLink> item(String kind, String id, List<String> songs) {
        return switch (kind) {
            case "playlist" -> of(MusicItem.Type.PLAYLIST, id);
            case "song" -> of(MusicItem.Type.TRACK, id);
            case "album" -> songs.isEmpty() ? of(MusicItem.Type.ALBUM, id) : of(MusicItem.Type.TRACK, songs.get(0));
            default -> Optional.empty();
        };
    }

    private static Optional<ShareLink> of(MusicItem.Type type, String id) {
        return Optional.of(new ShareLink(MusicItem.Provider.APPLE_MUSIC, type, id));
    }

    /**
     * Whether the URI is an https one of the music service. The whole authority is compared, so that user info, a port
     * or a trailing dot is refused; lower-cased, not compared ignoring case, which would let some non-ASCII letters
     * pass for ASCII ones.
     */
    private static boolean isAppleMusic(URI uri) {
        return "https".equalsIgnoreCase(uri.getScheme()) && uri.getRawAuthority() != null
            && HOST.equals(uri.getRawAuthority().toLowerCase(Locale.ROOT));
    }

    /** The values of every {@code i} in a query, which may be null. */
    private static List<String> songs(String query) {
        List<String> values = new ArrayList<>();
        if (query == null) {
            return values;
        }
        for (String parameter : query.split("&")) {
            int equals = parameter.indexOf('=');
            if (SONG_PARAMETER.equals(equals < 0 ? parameter : parameter.substring(0, equals))) {
                values.add(equals < 0 ? "" : parameter.substring(equals + 1));
            }
        }
        return values;
    }

    private static Optional<URI> uri(String link) {
        try {
            return Optional.of(new URI(link));
        } catch (URISyntaxException e) {
            return Optional.empty();
        }
    }

    @Override
    public String toString() {
        return "ShareLink[" + provider.label() + ":" + type.label() + "]";
    }
}
