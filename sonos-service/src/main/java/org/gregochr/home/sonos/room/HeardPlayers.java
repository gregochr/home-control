package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.UnaryOperator;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;

/**
 * What has been heard of each player, and what of it may have been missed since (ADR-0045). Every change is made
 * under the assembler's lock; reading one player's parts needs none.
 */
final class HeardPlayers {

    private final Map<PlayerId, PlayerParts> parts = new ConcurrentHashMap<>();
    /** What this run has sent, and what of it players were already loaded with when first read. */
    private final SentAddresses sent;
    private final UnaryOperator<String> own;

    /** {@code own} reads a relay address as the favourite's own. */
    HeardPlayers(UnaryOperator<String> own) {
        this.own = own;
        this.sent = new SentAddresses(this::loadedKeys);
    }

    SentAddresses sent() {
        return sent;
    }

    PlayerParts of(PlayerId player) {
        return parts.getOrDefault(player, PlayerParts.EMPTY);
    }

    Map<PlayerId, PlayerParts> parts() {
        return parts;
    }

    /** The media keys of what players are loaded with, as they say it and as a relay address stands for it. */
    private Set<String> loadedKeys() {
        Set<String> keys = new HashSet<>();
        for (PlayerParts held : parts.values()) {
            keys.add(MediaUris.key(held.mediaUri()));
            keys.add(MediaUris.key(own.apply(held.mediaUri())));
        }
        return keys;
    }

    /** Whether some player is loaded with this. */
    boolean loads(String key) {
        return loadedKeys().contains(key);
    }

    /** Takes an event's part of what a player says. */
    void reported(PlayerId player, PlayerReport report) {
        heard(player, report, UnaryOperator.identity());
    }

    /** The same of what was said before a loss: it does not say where a queue was filled from. */
    void reportedOld(PlayerId player, PlayerReport report) {
        boolean originLost = of(player).heard().originLost();
        heard(player, report, merged -> merged.originLost(originLost));
    }

    /** Takes all a service of a player says, which makes up for what was missed before it was asked. */
    void read(PlayerId player, EventService service, PlayerReport report) {
        heard(player, report, merged -> merged.heardWhole(service));
    }

    private void heard(PlayerId player, PlayerReport report, UnaryOperator<PlayerParts> then) {
        PlayerParts before = of(player);
        PlayerParts after = then.apply(before.merge(report));
        parts.put(player, after);
        after.foundSince(before).ifPresent(sent::found);
    }

    /**
     * What has been heard, as a report may stand by it: for the players it speaks of, a source counted lost is
     * marked lost, whether or not that has been told. What is held is not changed.
     */
    Map<PlayerId, PlayerParts> partsNow(BiPredicate<PlayerId, EventService> countedLost, PlayerId... spoken) {
        Map<PlayerId, PlayerParts> now = new HashMap<>(parts);
        for (PlayerId player : spoken) {
            for (EventService service : new EventService[] {EventService.AV_TRANSPORT,
                EventService.RENDERING_CONTROL}) {
                if (countedLost.test(player, service)) {
                    now.put(player, now.getOrDefault(player, PlayerParts.EMPTY).lost(service));
                }
            }
        }
        return now;
    }

    /** A change on this service of a player may have been missed. */
    void lost(PlayerId player, EventService service) {
        parts.put(player, of(player).lost(service));
    }

    /** Nothing more is heard of a player, so what was heard is only the last of it. */
    void unheard(PlayerId player) {
        parts.computeIfPresent(player, (key, old) -> old.unheard());
    }

    /** Nothing is heard of one that has gone to sleep or left, until it is read again. */
    void left(Topology before, Topology now) {
        List<PlayerId> here = now.players().stream().map(Player::id).toList();
        before.players().stream().map(Player::id).filter(id -> !here.contains(id)).forEach(this::unheard);
    }
}
