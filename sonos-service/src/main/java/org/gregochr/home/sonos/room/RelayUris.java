package org.gregochr.home.sonos.room;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The relay address a speaker is given in place of a favourite's own URI (docs/STEP-11.md 3.6):
 * {@code x-rincon-mp3radio://<ip>:<port>/radio/<favourite id>}. The id is all it takes to find the favourite again, so
 * an address from an earlier run, whatever the host's address was then, is still recognised.
 */
public final class RelayUris {

    private static final Pattern RELAY =
        Pattern.compile("x-rincon-mp3radio://[0-9.]{7,15}:[0-9]{1,5}/radio/([0-9a-f]{16})");

    private static final List<String> RADIO = List.of("x-sonosapi-stream:", "x-sonosapi-radio:", "x-sonosapi-hls:",
        "x-rincon-mp3radio:", "aac:", "hls-radio:");

    private static final Pattern ID = Pattern.compile("[0-9a-f]{16}");

    private RelayUris() {
    }

    /**
     * Builds a relay address.
     *
     * @param host the address speakers reach this service at
     * @param port the relay port
     * @param favouriteId the favourite's hashed id
     * @return the address, or empty if the host is not IPv4
     */
    public static Optional<String> of(InetAddress host, int port, String favouriteId) {
        return host instanceof Inet4Address ? Optional.of("x-rincon-mp3radio://" + host.getHostAddress() + ":" + port
            + "/radio/" + favouriteId) : Optional.empty();
    }

    /**
     * Reads the favourite a relay address names.
     *
     * @param uri any media URI, or null
     * @return the favourite's hashed id, or empty if the URI is not a relay address
     */
    public static Optional<String> favouriteId(String uri) {
        if (uri == null) {
            return Optional.empty();
        }
        Matcher matcher = RELAY.matcher(uri);
        return matcher.matches() ? Optional.of(matcher.group(1)) : Optional.empty();
    }

    /**
     * Tells whether a favourite's URI is a radio station's, the only kind worth learning.
     *
     * @param uri the favourite's own URI, or null
     * @return true if it is radio
     */
    public static boolean isRadio(String uri) {
        return uri != null && RADIO.stream().anyMatch(uri::startsWith);
    }

    /**
     * Tells whether a text has the form of a favourite's hashed id.
     *
     * @param id any text
     * @return true if it does
     */
    public static boolean isFavouriteId(String id) {
        return ID.matcher(id).matches();
    }

    /**
     * Tells whether two media URIs name the same thing, as state compares them.
     *
     * @param first a URI, or null
     * @param second a URI, or null
     * @return true if they do
     */
    public static boolean sameMedia(String first, String second) {
        return MediaUris.same(first, second);
    }

    /**
     * The URI state works with: a relay address is the favourite's own URI, from the copy kept when the relay took
     * the room, else from the catalogue.
     */
    static String unmapped(String uri, Catalogue catalogue, Map<String, String> held) {
        return favouriteId(uri).flatMap(id -> Optional.ofNullable(held.get(id)).or(() -> catalogue.favourites()
                .stream().filter(favourite -> favourite.id().equals(id) && favourite.uri() != null)
                .map(Catalogue.FavouriteEntry::uri).findFirst()))
            .orElse(uri);
    }
}
