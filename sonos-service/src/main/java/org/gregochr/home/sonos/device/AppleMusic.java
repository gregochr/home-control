package org.gregochr.home.sonos.device;

import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;

/**
 * How a speaker is told to play an Apple Music item over its local interface (docs/STEP-12.md section 1). The
 * account is the one added in the Sonos app; no password or token is held here.
 *
 * <p>Every constant of the table comes from SoCo's ShareLink plugin and is unofficial, so a speaker update can break
 * it. Probe 12.0 played all three forms as built here, with no {@code sid} or {@code sn}
 * (docs/STEP-12.md section 2).
 */
final class AppleMusic {

    // Sonos's service type for Apple Music (its service id 204, times 256, plus 7), as the descriptor other clients
    // send with such an item. From SoCo, and accepted by the speaker in probe 12.0.
    private static final String DESCRIPTOR = "SA_RINCON52231_X_#Svc52231-0-Token";

    // The reading of an address back: what the queue was filled from, not the current track's address. Probe 12.0
    // saw that reported exactly as sent for an item played from here. The allowance for a query, the x-sonos-http
    // scheme and the escape's case is for what another app might send. A track's own address (with a file
    // extension, or x-sonosapi-hls-static) reads as nothing, and so does the private libraryplaylist id that the
    // Sonos app reports for a playlist started from the person's own library.
    private static final Pattern ADDRESS = Pattern.compile(
        "(?:x-rincon-cpcontainer:|x-sonos-http:)?(?:[0-9a-fA-F]{8})?(album|playlist|song)%3[aA](.*)");
    private static final String SERVICE = "sid=204";

    private AppleMusic() {
    }

    /**
     * The table read back: the item an address names. Only its type and id are taken, so nothing else of the address
     * can reach a caller.
     *
     * @param uri the address, as a speaker gives it
     * @return the item, or empty if the address is not one of an Apple Music item
     */
    static Optional<MusicItem> read(String uri) {
        int query = uri.indexOf('?');
        boolean another = query >= 0 && Stream.of(uri.substring(query + 1).split("&"))
            .anyMatch(parameter -> parameter.startsWith("sid=") && !SERVICE.equals(parameter));
        Matcher address = ADDRESS.matcher(query < 0 ? uri : uri.substring(0, query));
        if (another || !address.matches()) {
            return Optional.empty();
        }
        MusicItem.Type type = switch (address.group(1)) {
            case "album" -> MusicItem.Type.ALBUM;
            case "playlist" -> MusicItem.Type.PLAYLIST;
            default -> MusicItem.Type.TRACK;
        };
        String id = address.group(2);
        return MusicItem.isId(MusicItem.Provider.APPLE_MUSIC, type, id)
            ? Optional.of(new MusicItem(MusicItem.Provider.APPLE_MUSIC, type, id)) : Optional.empty();
    }

    /**
     * The table: how an item is queued. From SoCo, and played as built in probe 12.0.
     *
     * @param item the item
     * @return what is sent for it
     */
    static SpeakerItem entry(MusicItem item) {
        String id = item.id();
        return switch (item.type()) {
            case ALBUM -> new SpeakerItem("x-rincon-cpcontainer:1004206calbum%3a" + id, "00040000album%3a" + id,
                "object.container.album.musicAlbum", DESCRIPTOR);
            case PLAYLIST -> new SpeakerItem("x-rincon-cpcontainer:1006206cplaylist%3a" + id,
                "1006206cplaylist%3a" + id, "object.container.playlistContainer", DESCRIPTOR);
            case TRACK -> new SpeakerItem("song%3a" + id, "10032020song%3a" + id, "object.item.audioItem.musicTrack",
                DESCRIPTOR);
            // MusicItem refuses an Apple Music station, which the compiler cannot tell.
            case STATION -> throw new IllegalArgumentException("A station is not queued");
        };
    }
}
