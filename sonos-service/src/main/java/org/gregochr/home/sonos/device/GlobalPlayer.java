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

    private GlobalPlayer() {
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
