package org.gregochr.home.sonos.device;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * How a speaker names a Global Player station (docs/STEP-12B.md section 3): {@code x-sonosapi-stream:global_svc_<n>}
 * with {@code sid=279}. Proven on a speaker: the favourites browse, the address sent and the address reported back
 * differ in {@code flags} and in the account's {@code sn}, so a station is its service and number and never the whole
 * address.
 *
 * <p>The reading is strict, as what it answers is shared by everything the relay knows: exactly this scheme, the
 * number and nothing else before the query, and exactly one {@code sid}, which is 279. An escaped or odd-case form is
 * no station, and is then treated as any other address is.
 */
public final class GlobalPlayer {

    private static final String SCHEME = "x-sonosapi-stream:";
    private static final String SERVICE = "sid=279";
    private static final String SID = "sid";

    /** The flags a speaker is sent. It rewrites them when it reports the address. */
    private static final String SENT = "?sid=279&flags=8292";
    /** The DIDL a station is sent with: proven on a speaker, with no account part anywhere. */
    private static final String ITEM_PREFIX = "10092064";
    private static final String BROADCAST = "object.item.audioItem.audioBroadcast";
    private static final String DESCRIPTOR = "SA_RINCON71431_";

    private GlobalPlayer() {
    }

    /**
     * Tells whether a text is a station's number.
     *
     * @param id the text
     * @return true for {@code global_svc_<n>}
     */
    public static boolean isNumber(String id) {
        return MusicItem.isId(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, id);
    }

    /**
     * The address a station is played at, by its number alone.
     *
     * @param number the station's number, {@code global_svc_<n>}
     * @return the address
     * @throws IllegalArgumentException if the text is no station's number
     */
    public static String uri(String number) {
        if (!isNumber(number)) {
            throw new IllegalArgumentException("Not a station's number");
        }
        return SCHEME + number + SENT;
    }

    /**
     * A station as something that is loaded like a favourite played directly, though no favourite lists it: its id is
     * the station's number, which no favourite's id can be, and it has no metadata, which is written when it is sent.
     *
     * @param number the station's number
     * @param title what the speaker is to call it; if empty it is called by its number
     * @param artUri its picture, or null
     * @return the station
     */
    public static Favourite station(String number, String title, String artUri) {
        String called = title.isEmpty() ? number : title;
        return new Favourite(number, called, FavouriteType.INSTANT_PLAY, uri(number), null, null, null, artUri);
    }

    /**
     * Tells whether a favourite is a station made by {@link #station}.
     *
     * @param favourite the favourite
     * @return true if it is
     */
    public static boolean isStation(Favourite favourite) {
        return isNumber(favourite.id());
    }

    /** How a speaker is told what a station is. */
    static SpeakerItem entry(String number) {
        return new SpeakerItem(uri(number), ITEM_PREFIX + number, BROADCAST, DESCRIPTOR);
    }

    /**
     * How a speaker is told what a station made by {@link #station} is.
     *
     * @param station the station
     * @return what goes into its metadata
     */
    public static SpeakerItem entry(Favourite station) {
        return entry(station.id());
    }

    /**
     * The station an address names, whichever app or favourite loaded it.
     *
     * @param uri an address, or null
     * @return the station, or empty if the address is not one of a Global Player station
     */
    public static Optional<MusicItem> read(String uri) {
        if (uri == null || !uri.startsWith(SCHEME)) {
            return Optional.empty();
        }
        int query = uri.indexOf('?');
        if (query < 0 || uri.indexOf('%', query) >= 0) {
            return Optional.empty();
        }
        String id = uri.substring(SCHEME.length(), query);
        List<String> services = Stream.of(uri.substring(query + 1).split("&"))
            .filter(parameter -> parameter.regionMatches(true, 0, SID, 0, SID.length())
                && (parameter.length() == SID.length() || parameter.charAt(SID.length()) == '='))
            .toList();
        return services.equals(List.of(SERVICE))
                && MusicItem.isId(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, id)
            ? Optional.of(new MusicItem(MusicItem.Provider.GLOBAL_PLAYER, MusicItem.Type.STATION, id))
            : Optional.empty();
    }
}
