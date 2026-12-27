package org.gregochr.home.platform.core.media;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * What a music service's share link points to (docs/STEP-12.md section 3, ADR-0040). The link is only read, never
 * fetched. The id is as the link has it and is not yet checked: see {@link #item()}.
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
        List<String[]> parameters = parameters(uri.get().getRawQuery());
        // An encoded name could be an i that is not seen as one, so none is taken.
        if (parameters.stream().anyMatch(parameter -> parameter[0].contains("%"))) {
            return Optional.empty();
        }
        List<String> songs = parameters.stream().filter(parameter -> SONG_PARAMETER.equals(parameter[0]))
            .map(parameter -> parameter.length > 1 ? parameter[1] : "").toList();
        return songs.size() > 1 ? Optional.empty() : link(parts[KIND_PART], parts[ID_PART], songs);
    }

    /**
     * The item the link is to.
     *
     * @return the item, or empty if the link's id is not one of its type
     */
    public Optional<MusicItem> item() {
        return MusicItem.isId(provider, type, id) ? Optional.of(new MusicItem(provider, type, id)) : Optional.empty();
    }

    private static Optional<ShareLink> link(String kind, String id, List<String> songs) {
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

    /** Each parameter of a query, which may be null, as its name and, if it has one, its value. */
    private static List<String[]> parameters(String query) {
        return query == null ? List.of()
            : Stream.of(query.split("&")).map(parameter -> parameter.split("=", 2)).toList();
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
