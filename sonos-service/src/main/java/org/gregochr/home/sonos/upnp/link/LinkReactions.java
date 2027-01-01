package org.gregochr.home.sonos.upnp.link;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;

/**
 * How the link reacts to its own changes. It is the first listener on the hub, so it runs on the hub's thread and
 * only enqueues: a new topology tracks its players and probes the new ones, and any topology or status change brings
 * the subscriptions in line (an online player is subscribed, the anchor moves when it goes). A player that comes
 * back online gets a full read of each service it holds, no more often than {@link ReturnReads} lets it.
 */
final class LinkReactions implements DeviceListener {

    private static final List<EventService> PER_PLAYER = List.of(EventService.AV_TRANSPORT,
        EventService.RENDERING_CONTROL);
    private static final List<EventService> ANCHORED = List.of(EventService.ZONE_GROUP_TOPOLOGY,
        EventService.CONTENT_DIRECTORY);

    private final PlayerHealth health;
    private final TopologyCache cache;
    private final Anchors anchors;
    private final SubscriptionManager subscriptions;
    private final Consumer<LinkKey> reads;
    private final Consumer<PlayerId> probeNew;
    private final ReturnReads returns;

    LinkReactions(PlayerHealth health, TopologyCache cache, Anchors anchors, SubscriptionManager subscriptions,
                  Consumer<LinkKey> reads, Consumer<PlayerId> probeNew, LongSupplier ticker, Scheduler scheduler,
                  Executor executor) {
        this.health = health;
        this.cache = cache;
        this.anchors = anchors;
        this.subscriptions = subscriptions;
        this.reads = reads;
        this.probeNew = probeNew;
        this.returns = new ReturnReads(ticker, scheduler, executor, health::usable, this::readFully);
    }

    /** No read that is waiting to be made is made after this. */
    void stop() {
        returns.stop();
    }

    @Override
    public void topologyChanged(Topology topology) {
        Set<PlayerId> named = topology.players().stream().map(Player::id).collect(Collectors.toSet());
        health.retain(named);
        returns.retain(named);
        for (Player player : topology.players()) {
            boolean appeared = health.track(player.id());
            health.located(player.id(), player.address(), player.bootSeq());
            if (appeared) {
                probeNew.accept(player.id());
            }
        }
        resync();
    }

    @Override
    public void statusChanged(PlayerId player) {
        resync();
        if (health.usable(player)) {
            returns.returned(player);
        }
    }

    /** A full read of each service a player holds, as the anchor it is or is not as this is asked. */
    private void readFully(PlayerId player) {
        PER_PLAYER.forEach(service -> reads.accept(new LinkKey(player, service)));
        boolean anchoring = cache.current().flatMap(topology -> anchors.peek(topology, health::usable))
            .filter(anchor -> anchor.id().equals(player)).isPresent();
        if (anchoring) {
            ANCHORED.forEach(service -> reads.accept(new LinkKey(player, service)));
        }
    }

    /** Brings the subscriptions in line with the topology, and moves the anchor (the one place it moves). */
    private void resync() {
        Topology topology = cache.current().orElse(null);
        if (topology == null) {
            return;
        }
        Map<LinkKey, SubscriptionManager.Want> wanted = new HashMap<>();
        Set<LinkKey> online = new HashSet<>();
        for (Player player : topology.players()) {
            add(wanted, online, player, PER_PLAYER, health.usable(player.id()));
        }
        Optional<Player> anchor = anchors.of(topology, health::usable);
        anchor.ifPresent(chosen -> add(wanted, online, chosen, ANCHORED, true));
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
