package org.gregochr.home.sonos.upnp;

import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.Track;

/**
 * Reads DIDL-Lite: a track's metadata, or the items of a browse. Every text a person sees goes through
 * {@link DeviceText} before it leaves here.
 */
public final class DidlParser {

    /** The most characters of a name, title or artist that is kept. */
    static final int TEXT_LENGTH = 200;

    private static final String PLACEHOLDER_PREFIX = "ZPSTR_";
    private static final String STREAM_SEPARATOR = " - ";

    private DidlParser() {
    }

    /**
     * Reads what is playing from a track's metadata. A radio track's text comes from {@code r:streamContent},
     * split on its first {@code " - "} into artist and title (or all title); other tracks use {@code dc:title},
     * {@code dc:creator} and {@code upnp:album}. Sonos placeholders such as {@code ZPSTR_CONNECTING} are absent.
     *
     * @param didl a DIDL-Lite document
     * @return the track, or empty if the document names nothing
     * @throws XmlRejectedException if the document is rejected or is not DIDL-Lite
     */
    public static Optional<Track> track(String didl) throws XmlRejectedException {
        List<DidlItem> items = items(didl);
        if (items.isEmpty()) {
            return Optional.empty();
        }
        DidlItem item = items.get(0);
        String title = item.title();
        String artist = item.creator();
        if (item.streamContent() != null) {
            String[] parts = splitStream(item.streamContent());
            artist = parts[0];
            title = parts[1];
        }
        if (title == null && artist == null && item.album() == null) {
            return Optional.empty();
        }
        return Optional.of(new Track(title, artist, item.album()));
    }

    /**
     * Reads the {@code upnp:class} of the first item of a DIDL-Lite document.
     *
     * @param didl a DIDL-Lite document, such as a favourite's {@code r:resMD}
     * @return the class, or empty if there is none
     * @throws XmlRejectedException if the document is rejected or is not DIDL-Lite
     */
    static Optional<String> classOf(String didl) throws XmlRejectedException {
        return items(didl).stream().findFirst().map(DidlItem::upnpClass);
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
            clean(node.childText("streamContent").orElse(null)),
            raw(node.childText("res").map(String::strip).orElse(null)),
            clean(node.childText("type").orElse(null)),
            raw(node.childText("resMD").orElse(null)));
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
