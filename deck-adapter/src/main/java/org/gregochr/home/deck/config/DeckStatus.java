package org.gregochr.home.deck.config;

import java.util.LinkedHashMap;
import java.util.Map;

import org.gregochr.home.deck.deck.DeviceReport;
import org.gregochr.home.deck.deck.UnresolvedKeys;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.client.follow.Freshness;
import org.gregochr.home.platform.client.follow.StreamLoop;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;

/** The informational {@code devices} health component: per service, its stream's link, age and counters. */
final class DeckStatus implements DeviceStatusProvider {

    private final DeckStreams streams;
    private final UnresolvedKeys unresolved;

    DeckStatus(DeckStreams streams, UnresolvedKeys unresolved) {
        this.streams = streams;
        this.unresolved = unresolved;
    }

    @Override
    public Map<String, Object> devices() {
        Map<String, Object> devices = new LinkedHashMap<>();
        for (ServiceName service : streams.services()) {
            Freshness.Reading reading = streams.freshness(service).read();
            StreamLoop loop = streams.loop(service);
            UnresolvedKeys.Counts keys = unresolved.read(service);
            devices.put(service.wire(), DeviceReport.describe(reading.link(), reading.activityAge(),
                loop.epochChanges(), loop.protocolErrors(), loop.skippedEvents(), keys.pending(),
                keys.unresolved()));
        }
        return devices;
    }
}
