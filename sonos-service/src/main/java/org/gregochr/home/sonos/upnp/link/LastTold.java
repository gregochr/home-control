package org.gregochr.home.sonos.upnp.link;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.gregochr.home.sonos.device.Following;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TransportState;

/**
 * The transport state, volume and mute the listeners were last told for each player, which the probe compares
 * with.
 */
final class LastTold {

    private record Told(TransportState transport, Integer volume, Boolean muted) {
    }

    /** What a player last said it is loaded with. */
    private record Loaded(SourceKind source, String uri) {
    }

    private final Map<PlayerId, Told> told = new ConcurrentHashMap<>();
    private final Map<PlayerId, Loaded> loaded = new ConcurrentHashMap<>();

    /** Whether what the player last said it is loaded with contradicts who the topology says leads it. */
    boolean contradicts(PlayerId player, PlayerId coordinator) {
        Loaded last = loaded.get(player);
        return last != null && Following.contradicts(last.source(), last.uri(), player, coordinator);
    }

    void update(PlayerId player, PlayerReport report) {
        if (report.source() != null && report.avTransportUri() != null) {
            loaded.put(player, new Loaded(report.source(), report.avTransportUri()));
        }
        told.merge(player, new Told(report.transport(), report.volume(), report.muted()),
            (old, now) -> new Told(now.transport() == null ? old.transport() : now.transport(),
                now.volume() == null ? old.volume() : now.volume(),
                now.muted() == null ? old.muted() : now.muted()));
    }

    TransportState transport(PlayerId player) {
        Told known = told.get(player);
        return known == null ? null : known.transport();
    }

    Integer volume(PlayerId player) {
        Told known = told.get(player);
        return known == null ? null : known.volume();
    }

    Boolean muted(PlayerId player) {
        Told known = told.get(player);
        return known == null ? null : known.muted();
    }
}
