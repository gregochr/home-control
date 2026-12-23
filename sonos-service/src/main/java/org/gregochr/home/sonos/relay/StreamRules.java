package org.gregochr.home.sonos.relay;

import java.util.Locale;
import java.util.Set;

/** What an answer's head must be for a station to be relayed (docs/STEP-11.md 3.2, point 3). */
final class StreamRules {

    static final int OK = 200;
    static final int METADATA_INTERVAL_MOST = 65_536;

    private static final Set<String> TYPES = Set.of("audio/mpeg", "audio/aac", "audio/aacp");

    private StreamRules() {
    }

    static boolean suitableHead(Upstream.Stream stream) {
        return TYPES.contains(mediaType(stream.contentType())) && !stream.hasLength()
            && stream.metadataInterval() >= 0 && stream.metadataInterval() <= METADATA_INTERVAL_MOST;
    }

    /** Whether two media types carry the same frames: {@code audio/aac} and {@code audio/aacp} do. */
    static boolean sameCodec(String type, String other) {
        return codec(type).equals(codec(other));
    }

    private static String codec(String type) {
        return "audio/aacp".equals(type) ? "audio/aac" : type;
    }

    /** The type without its parameters, in lower case; empty when there is none. */
    static String mediaType(String contentType) {
        if (contentType == null) {
            return "";
        }
        int parameters = contentType.indexOf(';');
        return (parameters < 0 ? contentType : contentType.substring(0, parameters)).strip().toLowerCase(Locale.ROOT);
    }
}
