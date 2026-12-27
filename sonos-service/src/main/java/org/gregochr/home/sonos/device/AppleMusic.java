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
 * <p>Every constant of the table comes from SoCo's ShareLink plugin and is unofficial: none has yet been proven on
 * this hardware, which probe 12.0 has still to do.
 */
final class AppleMusic {

    // From SoCo, still to be confirmed by probe 12.0: Sonos's service type for Apple Music (its service id 204,
    // times 256, plus 7), as the descriptor other clients send with such an item.
    private static final String DESCRIPTOR = "SA_RINCON52231_X_#Svc52231-0-Token";

    // The reading of an address back. Probe 12.0 has still to say what a speaker reports for an item: that the
    // query, the x-sonos-http scheme and the escape's case are all it changes is assumed. An address with a file
    // extension after the id would read as nothing.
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
     * The table: how an item is queued. From SoCo, still to be confirmed by probe 12.0.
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
