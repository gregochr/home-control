package org.gregochr.home.sonos.upnp;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.gregochr.home.sonos.device.SourceKind;

/**
 * Reads the kind of source from an AVTransport URI (STEP-4, "Source kind"). The AirPlay and Connect forms are
 * taken from public descriptions and checked on hardware in step 4e.
 */
public final class SourceKinds {

    private static final String VLI_PREFIX = "x-sonos-vli:";

    /** Prefix to kind. No prefix is the start of another, so the order does not matter. */
    private static final List<Map.Entry<String, SourceKind>> PREFIXES = List.of(
        Map.entry("x-rincon-queue:", SourceKind.QUEUE),
        Map.entry("x-sonosapi-stream:", SourceKind.RADIO),
        Map.entry("x-sonosapi-radio:", SourceKind.RADIO),
        Map.entry("x-sonosapi-hls:", SourceKind.RADIO),
        Map.entry("x-rincon-mp3radio:", SourceKind.RADIO),
        Map.entry("aac:", SourceKind.RADIO),
        Map.entry("hls-radio:", SourceKind.RADIO),
        Map.entry("x-sonos-htastream:", SourceKind.TV),
        Map.entry("x-rincon-stream:", SourceKind.LINEIN),
        Map.entry("x-rincon:", SourceKind.MEMBER),
        Map.entry("http:", SourceKind.STREAM),
        Map.entry("https:", SourceKind.STREAM));

    private SourceKinds() {
    }

    /**
     * Says where audio comes from.
     *
     * @param uri the AVTransport URI; null is treated as empty
     * @return the kind
     */
    public static SourceKind of(String uri) {
        if (uri == null || uri.isEmpty()) {
            return SourceKind.NONE;
        }
        if (uri.startsWith(VLI_PREFIX)) {
            return uri.toLowerCase(Locale.ROOT).contains("airplay") ? SourceKind.AIRPLAY : SourceKind.CONNECT;
        }
        return PREFIXES.stream().filter(entry -> uri.startsWith(entry.getKey())).map(Map.Entry::getValue)
            .findFirst().orElse(SourceKind.OTHER);
    }
}
