package org.gregochr.home.sonos.room;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.sonos.device.GlobalPlayer;

/**
 * The relay address a speaker is given in place of a favourite's own URI (docs/STEP-11.md 3.6):
 * {@code x-rincon-mp3radio://<ip>:<port>/radio/<favourite id>-<version>}, or {@code /radio/global_svc_<n>} for a
 * station played by its number (see {@link RelayKey}). The name is all it takes to find what was played again, so an
 * address from an earlier run, whatever the host's address was then, is still recognised.
 */
public final class RelayUris {

    private static final String NAMED = "(?:([0-9a-f]{16})-([0-9a-f]{16})|(global_svc_[0-9]{1,6}))";

    private static final Pattern RELAY =
        Pattern.compile("x-rincon-mp3radio://[0-9.]{7,15}:[0-9]{1,5}/radio/" + NAMED);

    private static final List<String> RADIO = List.of("x-sonosapi-stream:", "x-sonosapi-radio:", "x-sonosapi-hls:",
        "x-rincon-mp3radio:", "aac:", "hls-radio:");

    private static final Pattern PATH = Pattern.compile(NAMED);

    private RelayUris() {
    }

    /**
     * Builds a relay address.
     *
     * @param host the address speakers reach this service at
     * @param port the relay port
     * @param key the favourite and its version
     * @return the address, or empty if the host is not IPv4
     */
    public static Optional<String> of(InetAddress host, int port, RelayKey key) {
        return host instanceof Inet4Address ? Optional.of("x-rincon-mp3radio://" + host.getHostAddress() + ":" + port
            + "/radio/" + key.favouriteId() + (key.version().isEmpty() ? "" : "-" + key.version()))
            : Optional.empty();
    }

    /**
     * Reads what a relay address names.
     *
     * @param uri any media URI, or null
     * @return the favourite and its version, or empty if the URI is not a relay address
     */
    public static Optional<RelayKey> key(String uri) {
        return uri == null ? Optional.empty() : named(RELAY.matcher(uri));
    }

    /**
     * Reads what a request's path names, after {@code /radio/}.
     *
     * @param path the text
     * @return the favourite and its version, or empty if it has not that form
     */
    public static Optional<RelayKey> keyOfPath(String path) {
        return named(PATH.matcher(path));
    }

    /**
     * Reads the favourite a relay address names.
     *
     * @param uri any media URI, or null
     * @return the favourite's hashed id, or empty if the URI is not a relay address
     */
    public static Optional<String> favouriteId(String uri) {
        return key(uri).map(RelayKey::favouriteId);
    }

    private static Optional<RelayKey> named(Matcher matcher) {
        if (!matcher.matches()) {
            return Optional.empty();
        }
        String station = matcher.group(3);
        return Optional.of(station == null ? new RelayKey(matcher.group(1), matcher.group(2))
            : new RelayKey(station, ""));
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
     * The URI state works with: a relay address is the favourite's own URI, from the copy of that version kept when
     * the relay took the room, else from the catalogue.
     */
    static String unmapped(String uri, Catalogue catalogue, KeptVersions<String> held) {
        return key(uri).flatMap(key -> stationAddress(key).or(() -> held.get(key)).or(() -> catalogue.favourites()
                .stream().filter(favourite -> favourite.id().equals(key.favouriteId()) && favourite.uri() != null)
                .map(Catalogue.FavouriteEntry::uri).findFirst()))
            .orElse(uri);
    }

    /** The address of the station a name is the number of, which needs nothing kept. */
    private static Optional<String> stationAddress(RelayKey key) {
        return GlobalPlayer.isNumber(key.favouriteId())
            ? Optional.of(GlobalPlayer.uri(key.favouriteId())) : Optional.empty();
    }

    /** What a player that follows another reports it is loaded with: its leader, not any media. */
    private static final String FOLLOWS = "x-rincon:";

    /**
     * Tells whether a media URI is a relay address of a station played by its number.
     *
     * @param uri any media URI, or null
     * @return true if it is
     */
    public static boolean isStationName(String uri) {
        return favouriteId(uri).filter(GlobalPlayer::isNumber).isPresent();
    }

    /**
     * Whether a player's report says it is no longer loaded with a station this service loaded it with: other media
     * than before, or, when our last load of it put it on the relay, the station's own address in the relay's place.
     * A report that changes nothing, or that only says whom the player follows, says nothing.
     */
    static boolean leftStation(String number, String before, String now, boolean ownLoadRelayed) {
        if (now == null || now.equals(before) || now.startsWith(FOLLOWS)) {
            return false;
        }
        boolean named = favouriteId(now).filter(number::equals).isPresent();
        boolean own = GlobalPlayer.read(now).filter(item -> item.id().equals(number)).isPresent();
        return !named && (!own || ownLoadRelayed && isStationName(before));
    }
}
