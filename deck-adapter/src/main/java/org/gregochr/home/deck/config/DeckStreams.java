package org.gregochr.home.deck.config;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.events.Freshness;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MirrorListener;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.StreamEnvironment;
import org.gregochr.home.deck.events.StreamLoop;
import org.gregochr.home.deck.events.StreamSettings;

/** The two services' mirrors, freshness states and stream loops, built from the layout and the settings. */
final class DeckStreams {

    private final Map<ServiceName, Mirror> mirrors = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, Freshness> freshness = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, StreamLoop> loops = new EnumMap<>(ServiceName.class);
    private final List<MirrorListener> listeners = new CopyOnWriteArrayList<>();

    DeckStreams(DeckLayout layout, StreamSettings settings, StreamEnvironment environment) {
        for (ServiceName service : ServiceName.values()) {
            Mirror mirror = new Mirror(service, settings.maxResources(), this::announce);
            Freshness state = new Freshness(settings.freshWindow());
            mirrors.put(service, mirror);
            freshness.put(service, state);
            loops.put(service, new StreamLoop(service, layout.eventsUri(service), settings, environment, mirror,
                state));
        }
    }

    /** Adds a listener told after each applied change, on the connection's thread; it must not block. */
    void addListener(MirrorListener listener) {
        listeners.add(listener);
    }

    private void announce(ServiceName service) {
        listeners.forEach(listener -> listener.changed(service));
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
