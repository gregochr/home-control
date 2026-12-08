package org.gregochr.home.deck.config;

import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.deck.deck.DeviceReport;
import org.gregochr.home.deck.deck.UnresolvedKeys;
import org.gregochr.home.deck.events.Freshness;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.StreamLoop;
import org.gregochr.home.platform.web.DeviceStatusProvider;

/** The informational {@code devices} health component: per service, its stream's link, age and counters. */
final class DeckStatus implements DeviceStatusProvider {

    private final DeckStreams streams;
    private final UnresolvedKeys unresolved;
    private final Clock clock;

    DeckStatus(DeckStreams streams, UnresolvedKeys unresolved, Clock clock) {
        this.streams = streams;
        this.unresolved = unresolved;
        this.clock = clock;
    }

    @Override
    public Map<String, Object> devices() {
        Instant now = clock.instant();
        Map<String, Object> devices = new LinkedHashMap<>();
        for (ServiceName service : ServiceName.values()) {
            Freshness freshness = streams.freshness(service);
            StreamLoop loop = streams.loop(service);
            devices.put(service.wire(), DeviceReport.describe(freshness.link(now), freshness.activityAge(now),
                loop.epochChanges(), loop.protocolErrors(), unresolved.pending(service),
                unresolved.unresolved(service)));
        }
        return devices;
    }
}
