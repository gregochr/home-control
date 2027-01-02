package org.gregochr.home.deck.deck;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.platform.client.follow.LinkState;

/**
 * What the informational {@code devices} health component says about one service's stream (STEP-5, "Health and
 * liveness"). Counts and words only: no URL, address, key or value.
 */
public final class DeviceReport {

    private DeviceReport() {
    }

    /**
     * Describes one stream.
     *
     * @param link the stream's link state
     * @param activityAge how long ago the stream was last heard, or null if never
     * @param epochChanges how often the service's epoch changed
     * @param protocolErrors how many payloads broke the stream's sequence
     * @param skippedEvents how many times an event was given up as unusable
     * @param pending configured keys the state lacks while the service may still be discovering them
     * @param unresolved configured keys the state lacks after the grace period
     * @return the report, in a stable order
     */
    public static Map<String, Object> describe(LinkState link, Duration activityAge, int epochChanges,
            int protocolErrors, int skippedEvents, int pending, int unresolved) {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("link", link.wire());
        report.put("lastActivityAgeSeconds", activityAge == null ? null : activityAge.toSeconds());
        report.put("epochChanges", epochChanges);
        report.put("protocolErrors", protocolErrors);
        report.put("skippedEvents", skippedEvents);
        report.put("pendingKeys", pending);
        report.put("unresolved", unresolved);
        return report;
    }
}
