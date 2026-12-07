package org.gregochr.home.sonos.upnp.link;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.Topology;

/**
 * How the link reacts to its own changes. It is the first listener on the hub, so it runs on the hub's thread and
 * only enqueues: a new topology tracks its players and probes the new ones, and any topology or status change brings
 * the subscriptions in line (an online player is subscribed, the anchor moves when it goes). A player that comes
 * back online gets a full read of each service it holds.
 */
final class LinkReactions implements DeviceListener {

    private static final List<EventService> PER_PLAYER = List.of(EventService.AV_TRANSPORT,
        EventService.RENDERING_CONTROL);
    private static final List<EventService> ANCHORED = List.of(EventService.ZONE_GROUP_TOPOLOGY,
        EventService.CONTENT_DIRECTORY);

    private final PlayerHealth health;
    private final TopologyCache cache;
    private final SubscriptionManager subscriptions;
    private final Executor executor;
    private final Consumer<LinkKey> reads;
    private final Consumer<PlayerId> probeNew;

    LinkReactions(PlayerHealth health, TopologyCache cache, SubscriptionManager subscriptions, Executor executor,
                  Consumer<LinkKey> reads, Consumer<PlayerId> probeNew) {
        this.health = health;
        this.cache = cache;
        this.subscriptions = subscriptions;
        this.executor = executor;
        this.reads = reads;
        this.probeNew = probeNew;
    }

    @Override
    public void topologyChanged(Topology topology) {
        health.retain(topology.players().stream().map(Player::id).collect(Collectors.toSet()));
        for (Player player : topology.players()) {
            if (health.track(player.id())) {
                executor.execute(() -> probeNew.accept(player.id()));
            }
        }
        resync();
    }

    @Override
    public void statusChanged(PlayerId player) {
        resync();
        if (usable(health.status(player))) {
            Optional<Player> anchor = cache.current().flatMap(topology -> Anchors.of(topology, this::usable));
            PER_PLAYER.forEach(service -> reads.accept(new LinkKey(player, service)));
            if (anchor.isPresent() && anchor.get().id().equals(player)) {
                ANCHORED.forEach(service -> reads.accept(new LinkKey(player, service)));
            }
        }
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        // Reports are for the state assembler, not for the link itself.
    }

    @Override
    public void favouritesChanged() {
        // Nothing to do here.
    }

    @Override
    public void householdChanged() {
        // Nothing to do here.
    }

    private boolean usable(PlayerId player) {
        return usable(health.status(player));
    }

    private boolean usable(PlayerStatus status) {
        return status.online() && !status.apiDisabled();
    }

    private void resync() {
        Topology topology = cache.current().orElse(null);
        if (topology == null) {
            return;
        }
        Map<LinkKey, SubscriptionManager.Want> wanted = new HashMap<>();
        Set<LinkKey> online = new HashSet<>();
        for (Player player : topology.players()) {
            add(wanted, online, player, PER_PLAYER, usable(player.id()));
        }
        Anchors.of(topology, this::usable).ifPresent(anchor -> add(wanted, online, anchor, ANCHORED, true));
        subscriptions.sync(wanted, online);
    }

    private static void add(Map<LinkKey, SubscriptionManager.Want> wanted, Set<LinkKey> online, Player player,
                            List<EventService> services, boolean usable) {
        for (EventService service : services) {
            LinkKey key = new LinkKey(player.id(), service);
            wanted.put(key, new SubscriptionManager.Want(player.address(), player.bootSeq()));
            if (usable) {
                online.add(key);
            }
        }
    }
}
