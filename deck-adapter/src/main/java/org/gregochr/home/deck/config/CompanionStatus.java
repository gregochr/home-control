package org.gregochr.home.deck.config;

import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;

/**
 * The informational {@code devices} health component with Companion added (STEP-5, "Health and liveness"): what
 * {@link DeckStatus} reports for each stream, and {@code companion: {reachable, pending, missing, parked}}. Counts
 * and a flag only: no URL, address, variable name or value.
 */
final class CompanionStatus implements DeviceStatusProvider {

    static final String COMPANION = "companion";

    private final DeviceStatusProvider streams;
    private final Pusher pusher;

    CompanionStatus(DeviceStatusProvider streams, Pusher pusher) {
        this.streams = streams;
        this.pusher = pusher;
    }

    @Override
    public Map<String, Object> devices() {
        Map<String, Object> devices = new LinkedHashMap<>(streams.devices());
        devices.put(COMPANION, pusher.report());
        return devices;
    }
}
