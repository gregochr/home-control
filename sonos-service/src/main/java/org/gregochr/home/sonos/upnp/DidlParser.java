package org.gregochr.home.sonos.upnp;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;

/**
 * Reads DIDL-Lite: a track's metadata, or the items of a browse. Every text a person sees goes through
 * {@link DeviceText} before it leaves here.
 */
public final class DidlParser {

    /** The most characters of a name, title or artist that is kept. */
    static final int TEXT_LENGTH = 200;

    private static final String PLACEHOLDER_PREFIX = "ZPSTR_";
    private static final String NOT_IMPLEMENTED = "NOT_IMPLEMENTED";
    private static final String STREAM_SEPARATOR = " - ";

    private DidlParser() {
    }

    /**
     * Reads what is playing from a track's metadata. A radio track's text comes from {@code r:streamContent},
     * split on its first {@code " - "} into artist and title (or all title), unless it is a list of fields, which
     * gives title, artist and album ({@link StreamFields}); other tracks use {@code dc:title},
     * {@code dc:creator} and {@code upnp:album}. Sonos placeholders such as {@code ZPSTR_CONNECTING} are absent.
     *
     * @param didl a DIDL-Lite document
     * @return the track, or empty if the document names nothing
     * @throws XmlRejectedException if the document is rejected or is not DIDL-Lite
     */
    public static Optional<Track> track(String didl) throws XmlRejectedException {
        return firstItem(didl).flatMap(DidlParser::trackOf);
    }

    private static Optional<Track> trackOf(DidlItem item) {
        Track track = item.streamContent() == null
            ? new Track(item.title(), item.creator(), item.album()) : streamed(item);
        return track.title() == null && track.artist() == null && track.album() == null
            ? Optional.empty() : Optional.of(track);
    }

    /** The track a station's now-playing text names. A list of fields is read whole, before any cut to length. */
    private static Track streamed(DidlItem item) {
        Optional<StreamFields> fields = StreamFields.read(item.streamContent().strip(), DidlParser::clean);
        if (fields.isPresent()) {
            return new Track(fields.get().title(), fields.get().artist(), fields.get().album());
        }
        String line = clean(item.streamContent());
        if (line == null) {
            return new Track(item.title(), item.creator(), item.album());
        }
        String[] parts = splitStream(line);
        return new Track(parts[1], parts[0], item.album());
    }

    /**
     * Reads what a speaker says about the current track, as a three-way state. A missing value is absent. After
     * dropping a BOM and surrounding whitespace, an empty value, {@code NOT_IMPLEMENTED} or a well-formed document
     * that names nothing is cleared. Anything else that cannot be read leaves the track absent (it costs only the
     * track). A document with a DTD or an entity is an attack and is
     * rejected, not parsed.
     *
     * @param metadata the track metadata value, or null when the variable was not carried
     * @return the state
     * @throws XmlRejectedException if the document is an attack or breaks the parser's limits
     */
    static TrackState trackState(String metadata) throws XmlRejectedException {
        if (metadata == null) {
            return TrackState.ABSENT;
        }
        String text = metadata.replace("\uFEFF", "").strip();
        if (text.isEmpty() || NOT_IMPLEMENTED.equals(text)) {
            return TrackState.CLEARED;
        }
        if (text.charAt(0) != '<') {
            return TrackState.ABSENT;
        }
        try {
            return firstItem(text).flatMap(item -> trackOf(item).<TrackState>map(
                    track -> new TrackState.Present(track, art(item))))
                .orElse(TrackState.CLEARED);
        } catch (XmlRejectedException e) {
            rethrowIfAttack(e);
            return TrackState.ABSENT;
        }
    }

    /**
     * Reads the art of the first item of a DIDL-Lite document that is the metadata of what is loaded (the
     * {@code AVTransportURIMetaData}, such as a radio station's). The art is optional, so a document that cannot be
     * read, or that the parser rejects (a DTD, too deep, too many elements), names no art and costs nothing else: the
     * read or event it came in still counts.
     *
     * @param didl the metadata, or null
     * @return the art reference, or null if the document names none or cannot be read
     */
    static ArtRef artOf(String didl) {
        if (didl == null || didl.isBlank()) {
            return null;
        }
        try {
            return firstItem(didl).map(DidlParser::art).orElse(null);
        } catch (XmlRejectedException e) {
            return null;
        }
    }

    private static ArtRef art(DidlItem item) {
        return item.albumArtUri() == null ? null : new ArtRef(item.albumArtUri());
    }

    /**
     * Passes an attack or a limit on; an ordinary parse failure returns, so the caller drops only the nested document.
     *
     * @param e what the nested parse threw
     * @throws XmlRejectedException the same exception, if it was an attack or a limit
     */
    static void rethrowIfAttack(XmlRejectedException e) throws XmlRejectedException {
        if (e.rejection().badReason() == BadReason.XML_REJECTED) {
            throw e;
        }
    }

    /**
     * Reads the {@code upnp:class} of the first item of a DIDL-Lite document.
     *
     * @param didl a DIDL-Lite document, such as a favourite's {@code r:resMD}
     * @return the class, or empty if there is none
     * @throws XmlRejectedException if the document is rejected or is not DIDL-Lite
     */
    static Optional<String> classOf(String didl) throws XmlRejectedException {
        return firstItem(didl).map(DidlItem::upnpClass);
    }

    /**
     * Reads the first item or container of a DIDL-Lite document.
     *
     * @param didl a DIDL-Lite document, such as a favourite's {@code r:resMD}
     * @return the item, or empty if the document has none
     * @throws XmlRejectedException if the document is rejected or is not DIDL-Lite
     */
    static Optional<DidlItem> firstItem(String didl) throws XmlRejectedException {
        return items(didl).stream().findFirst();
    }

    /**
     * Reads every item and container of a DIDL-Lite document.
     *
     * @param didl the document
     * @return the items, in document order
     * @throws XmlRejectedException if the document is rejected or its root is not {@code DIDL-Lite}
     */
    static List<DidlItem> items(String didl) throws XmlRejectedException {
        XmlNode root = SecureXml.parse(didl);
        if (!"DIDL-Lite".equals(root.name())) {
            throw new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE);
        }
        return root.children().stream()
            .filter(node -> "item".equals(node.name()) || "container".equals(node.name()))
            .map(DidlParser::read)
            .toList();
    }

    private static DidlItem read(XmlNode node) {
        return new DidlItem(
            node.attribute("id").orElse(""),
            clean(node.childText("title").orElse(null)),
            clean(node.childText("creator").orElse(null)),
            clean(node.childText("album").orElse(null)),
            clean(node.childText("class").orElse(null)),
            raw(node.childText("streamContent").orElse(null)),
            raw(node.childText("res").map(String::strip).orElse(null)),
            clean(node.childText("type").orElse(null)),
            raw(node.childText("resMD").orElse(null)),
            raw(node.childText("albumArtURI").map(String::strip).orElse(null)));
    }

    private static String[] splitStream(String streamContent) {
        int at = streamContent.indexOf(STREAM_SEPARATOR);
        if (at > 0) {
            // The text is already cleaned and stripped, so a non-empty prefix is a clean artist.
            String artist = streamContent.substring(0, at);
            String title = clean(streamContent.substring(at + STREAM_SEPARATOR.length()));
            if (title != null) {
                return new String[] {artist, title};
            }
        }
        return new String[] {null, streamContent};
    }

    private static String clean(String text) {
        if (text == null) {
            return null;
        }
        String cleaned = DeviceText.sanitize(text, TEXT_LENGTH).strip();
        return cleaned.isEmpty() || cleaned.startsWith(PLACEHOLDER_PREFIX) ? null : cleaned;
    }

    private static String raw(String text) {
        return text == null || text.isBlank() ? null : text;
    }
}
