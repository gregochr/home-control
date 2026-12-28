package org.gregochr.home.deck.config;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MirrorFeed;
import org.gregochr.home.deck.events.MirrorListener;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.client.follow.Freshness;
import org.gregochr.home.platform.client.follow.StreamEnvironment;
import org.gregochr.home.platform.client.follow.StreamLoop;
import org.gregochr.home.platform.client.follow.StreamSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The services' mirrors, freshness states and stream loops, built from the layout and the settings. Every service has
 * a mirror and a freshness state; only those the deck follows have a loop.
 */
final class DeckStreams {

    private static final Logger LOG = LoggerFactory.getLogger(DeckStreams.class);
    /** The most resources each mirror keeps. */
    private static final int MAX_RESOURCES = 1_000;

    private final Map<ServiceName, Mirror> mirrors = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, Freshness> freshness = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, StreamLoop> loops = new EnumMap<>(ServiceName.class);
    private final List<MirrorListener> listeners = new CopyOnWriteArrayList<>();
    private final List<ServiceName> services;

    DeckStreams(DeckLayout layout, StreamSettings settings, StreamEnvironment environment) {
        for (ServiceName service : ServiceName.values()) {
            Mirror mirror = new Mirror(service, MAX_RESOURCES, this::announce);
            Freshness state = new Freshness(settings.freshWindow(), environment.ticker());
            mirrors.put(service, mirror);
            freshness.put(service, state);
        }
        services = layout.services();
        for (ServiceName service : services) {
            loops.put(service, new StreamLoop(MirrorFeed.stream(service, layout.eventsUri(service)), settings,
                environment, freshness.get(service), new MirrorFeed(mirrors.get(service), layout.clientId())));
        }
    }

    /** Adds a listener told after each applied change, on the connection's thread; it must not block. */
    void addListener(MirrorListener listener) {
        listeners.add(listener);
    }

    /** Tells every listener on its own: one that throws is logged (never with a payload), the rest still hear. */
    void announce(ServiceName service) {
        for (MirrorListener listener : listeners) {
            try {
                listener.changed(service);
            } catch (RuntimeException e) {
                LOG.warn("A listener of the {} mirror threw {}; the others are still told", service.wire(),
                    e.getClass().getSimpleName());
            }
        }
    }

    /** The services with a stream loop. */
    List<ServiceName> services() {
        return services;
    }

    Mirror mirror(ServiceName service) {
        return mirrors.get(service);
    }

    Freshness freshness(ServiceName service) {
        return freshness.get(service);
    }

    StreamLoop loop(ServiceName service) {
        return loops.get(service);
    }
}
