package org.gregochr.home.sonos.upnp;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.TransportState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maps Sonos's transport state names to the service's. A name it does not know becomes {@code STOPPED}, and is
 * logged once per value (at most {@value #MAX_LOGGED} distinct values, so a hostile speaker cannot grow the set).
 */
public final class TransportStates {

    private static final Logger LOG = LoggerFactory.getLogger(TransportStates.class);
    private static final int MAX_LOGGED = 16;
    private static final int LOGGED_LENGTH = 32;

    private final Set<String> logged = ConcurrentHashMap.newKeySet();

    /**
     * Maps a name.
     *
     * @param name {@code PLAYING}, {@code PAUSED_PLAYBACK}, {@code STOPPED}, {@code TRANSITIONING},
     *     {@code NO_MEDIA_PRESENT}, or anything else
     * @return the state
     */
    public TransportState map(String name) {
        return switch (name == null ? "" : name) {
            case "PLAYING" -> TransportState.PLAYING;
            case "PAUSED_PLAYBACK" -> TransportState.PAUSED;
            case "STOPPED" -> TransportState.STOPPED;
            case "TRANSITIONING" -> TransportState.TRANSITIONING;
            case "NO_MEDIA_PRESENT" -> TransportState.NO_MEDIA;
            default -> unknown(name);
        };
    }

    private TransportState unknown(String name) {
        String shown = DeviceText.sanitize(name, LOGGED_LENGTH);
        if (logged.size() < MAX_LOGGED && logged.add(shown)) {
            LOG.warn("Unknown transport state {}; treating it as STOPPED", shown);
        }
        return TransportState.STOPPED;
    }
}
