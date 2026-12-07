package org.gregochr.home.sonos.upnp.link;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.TransportState;

/** The transport state and volume the listeners were last told for each player, which the probe compares with. */
final class LastTold {

    private record Told(TransportState transport, Integer volume) {
    }

    private final Map<PlayerId, Told> told = new ConcurrentHashMap<>();

    void update(PlayerId player, PlayerReport report) {
        told.merge(player, new Told(report.transport(), report.volume()), (old, now) -> new Told(
            now.transport() == null ? old.transport() : now.transport(),
            now.volume() == null ? old.volume() : now.volume()));
    }

    TransportState transport(PlayerId player) {
        Told known = told.get(player);
        return known == null ? null : known.transport();
    }

    Integer volume(PlayerId player) {
        Told known = told.get(player);
        return known == null ? null : known.volume();
    }
}
