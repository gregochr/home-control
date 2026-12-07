package org.gregochr.home.sonos.upnp;

import java.util.Optional;

import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TransportState;

/**
 * Reads a {@code LastChange} document (the second layer of a NOTIFY, parsed after the property set has unescaped
 * it) into a partial {@link PlayerReport}: only what the event carries. AVTransport and RenderingControl
 * variables are both read; unknown variables are ignored, and so is a value that is not what the variable should
 * hold.
 */
public final class LastChangeParser {

    private static final String MASTER = "Master";
    private static final int MAX_VOLUME = 100;

    private final TransportStates transportStates;

    /**
     * Creates a parser.
     *
     * @param transportStates the mapping of transport state names, which logs an unknown one once
     */
    public LastChangeParser(TransportStates transportStates) {
        this.transportStates = transportStates;
    }

    /**
     * Reads the variables of an event.
     *
     * @param lastChange the {@code LastChange} text
     * @return what it carries
     * @throws XmlRejectedException if the document, or the DIDL inside {@code CurrentTrackMetaData}, is rejected
     */
    public PlayerReport parse(String lastChange) throws XmlRejectedException {
        XmlNode event = SecureXml.parse(lastChange);
        XmlNode instance = event.child("InstanceID")
            .orElseThrow(() -> new XmlRejectedException(Rejection.UNEXPECTED_STRUCTURE));
        Collected collected = new Collected();
        for (XmlNode variable : instance.children()) {
            collected.apply(variable);
        }
        return collected.report();
    }

    /** The variables read so far. */
    private final class Collected {

        private TransportState transport;
        private String uri;
        private String trackUri;
        private Track track;
        private String enqueued;
        private Integer volume;
        private Boolean muted;
        private Boolean fixed;

        void apply(XmlNode variable) throws XmlRejectedException {
            String value = variable.attribute("val").orElse(null);
            if (value == null) {
                return;
            }
            switch (variable.name()) {
                case "TransportState" -> transport = transportStates.map(value);
                case "AVTransportURI" -> uri = value;
                case "CurrentTrackURI" -> trackUri = value;
                case "CurrentTrackMetaData" -> trackOf(value).ifPresent(parsed -> track = parsed);
                case "EnqueuedTransportURIMetaData" -> enqueued = value.isBlank() ? null : value;
                case "Volume" -> masterOnly(variable, () -> percent(value).ifPresent(parsed -> volume = parsed));
                case "Mute" -> masterOnly(variable, () -> flag(value).ifPresent(parsed -> muted = parsed));
                case "OutputFixed" -> flag(value).ifPresent(parsed -> fixed = parsed);
                default -> {
                    // A variable the service does not use.
                }
            }
        }

        PlayerReport report() {
            SourceKind source = uri == null ? null : SourceKinds.of(uri);
            return new PlayerReport(transport, uri, source, trackUri, track, enqueued, volume, muted, fixed);
        }
    }

    private static void masterOnly(XmlNode variable, Runnable read) {
        if (MASTER.equals(variable.attribute("channel").orElse(null))) {
            read.run();
        }
    }

    private static Optional<Track> trackOf(String metadata) throws XmlRejectedException {
        // The value is a DIDL-Lite document, or empty, or NOT_IMPLEMENTED.
        return metadata.startsWith("<") ? DidlParser.track(metadata) : Optional.empty();
    }

    private static Optional<Integer> percent(String value) {
        try {
            int parsed = Integer.parseInt(value.strip());
            return parsed >= 0 && parsed <= MAX_VOLUME ? Optional.of(parsed) : Optional.empty();
        } catch (NumberFormatException e) {
            // Not a number: the volume is left as it was.
            return Optional.empty();
        }
    }

    private static Optional<Boolean> flag(String value) {
        return switch (value.strip()) {
            case "1" -> Optional.of(true);
            case "0" -> Optional.of(false);
            default -> Optional.empty();
        };
    }
}
