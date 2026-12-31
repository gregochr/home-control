package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The eventing half of the link: the local address speakers send events to, the subscriptions and the NOTIFY
 * listener. When no acceptable local address can be chosen, eventing is off: no SUBSCRIBE is sent, commands still
 * work, state comes from the probe, and the household reports {@code eventsSilent}.
 *
 * <p>With no {@code advertise-ip} and no seed to route towards, the first choice is made against the SSDP group,
 * which may leave through another interface than the speakers' own. So before the first SUBSCRIBE, once a speaker
 * is known, the choice is made again against that speaker's address, once, and replaces the first when it is
 * acceptable.
 */
final class Eventing {

    private static final Logger LOG = LoggerFactory.getLogger(Eventing.class);
    private static final long MAX_BODY = 2L * 1024 * 1024;

    private final LinkSettings settings;
    private final SpeakerAddresses addresses;
    private final TopologyCache cache;
    private final Consumer<LinkKey> reads;
    private final Sources sources;
    private final EventProcessor processor;
    private final GenaClient gena;
    private final SubscriptionManager subscriptions;
    private final NotifyListener listener;
    private volatile LocalAddress.Choice local = new LocalAddress.Choice(null, "not started");
    private volatile boolean towardsSpeaker;
    private boolean rechosen;

    Eventing(LinkSettings settings, LinkClocks clocks, Scheduler scheduler, Executor executor,
             SpeakerAddresses addresses, PlayerHealth health, TopologyCache cache, ListenerHub hub,
             Consumer<LinkKey> reads, AppliedCounters applied, LastTold told, Sources sources) {
        this.settings = settings;
        this.addresses = addresses;
        this.cache = cache;
        this.reads = reads;
        this.gena = new GenaClient(settings.connectTimeout(), MAX_BODY);
        EventProcessor processor = new EventProcessor(new LastChangeParser(new TransportStates()), hub, applied,
            told, sources, reads);
        this.sources = sources;
        this.processor = processor;
        this.subscriptions = new SubscriptionManager(gena, clocks, scheduler, executor, settings.timings(), health,
            new Owner(processor, hub));
        this.listener = new NotifyListener(settings.eventBind(), this::hostAndPort, this::playerHosts, new Target(),
            settings.timings(), clocks.ticker());
    }

    SubscriptionManager subscriptions() {
        return subscriptions;
    }

    /** Chooses the local address and starts the listener; logs why when eventing stays off. */
    void start() {
        local = LocalAddress.choose(settings.advertiseIp(), settings.seeds().stream().findFirst()
            .map(InetSocketAddress::getAddress), settings.route());
        addresses.own(Optional.ofNullable(local.address()));
        towardsSpeaker = settings.advertiseIp().isPresent() || !settings.seeds().isEmpty();
        if (!local.accepted()) {
            LOG.error("Eventing is off: {}. Set advertise-ip to the address speakers can reach; commands still "
                + "work and state comes from the probe", local.reason());
            return;
        }
        try {
            listener.start();
            sources.liveness(subscriptions::live);
            sources.leases(subscriptions::leaseOver);
            sources.startUnheard();
            LOG.info("Events are sent to the local address chosen: {}", local.reason());
        } catch (IOException e) {
            LOG.error("The NOTIFY listener could not start: {}. Eventing is off", e.getClass().getSimpleName());
            local = new LocalAddress.Choice(null, "the NOTIFY listener could not bind");
            addresses.own(Optional.empty());
        }
    }

    boolean off() {
        return !local.accepted();
    }

    boolean silent() {
        return off() || subscriptions.anySilent();
    }

    void unsubscribeAll() {
        subscriptions.closeAndUnsubscribe();
    }

    void stopListener() {
        listener.stop();
    }

    void close() {
        gena.close();
    }

    int port() {
        return listener.port();
    }

    boolean listenerIdle() {
        return listener.idle();
    }

    Liveness listenerLiveness() {
        return local.accepted() ? listener.liveness() : Liveness.OK;
    }

    /** Chooses the local address again, against the first speaker known, if it was not chosen towards one. */
    private synchronized void rechooseOnce() {
        if (rechosen || towardsSpeaker || !local.accepted()) {
            return;
        }
        Optional<InetAddress> speaker = cache.current().flatMap(topology -> topology.players().stream().findFirst())
            .map(player -> player.address().getAddress());
        if (speaker.isEmpty()) {
            return;
        }
        rechosen = true;
        LocalAddress.Choice better = LocalAddress.choose(Optional.empty(), speaker, settings.route());
        if (better.accepted()) {
            local = better;
            addresses.own(Optional.of(better.address()));
            LOG.info("Events are sent to the local address chosen: {}", better.reason());
        } else {
            LOG.warn("The route to a speaker gave no usable local address ({}); the first choice stays",
                better.reason());
        }
    }

    private Optional<String> hostAndPort() {
        LocalAddress.Choice choice = local;
        if (!choice.accepted() || !listener.running()) {
            return Optional.empty();
        }
        return Optional.of(choice.address().getHostAddress() + ":" + listener.port());
    }

    private Collection<InetAddress> playerHosts() {
        return cache.current().map(Topology::players)
            .map(players -> players.stream().map(player -> player.address().getAddress()).toList())
            .orElse(List.of());
    }

    /** What the subscription manager needs from the link. */
    private final class Owner implements SubscriptionOwner {

        private final EventProcessor processor;
        private final ListenerHub hub;

        Owner(EventProcessor processor, ListenerHub hub) {
            this.processor = processor;
            this.hub = hub;
        }

        @Override
        public Optional<String> callbackBase() {
            rechooseOnce();
            return hostAndPort().map(hostAndPort -> "http://" + hostAndPort);
        }

        @Override
        public Lane.Sink sinkFor(LinkKey key) {
            return processor.sinkFor(key);
        }

        @Override
        public void fullRead(LinkKey key) {
            reads.accept(key);
        }

        @Override
        public long lost(LinkKey key) {
            return sources.lost(key);
        }

        @Override
        public void silenceChanged() {
            hub.householdChanged();
        }
    }

    /** What the NOTIFY listener needs from the link. */
    private final class Target implements NotifyListener.Target {

        @Override
        public Optional<TokenInfo> lookup(String token) {
            return subscriptions.lookup(token);
        }

        @Override
        public void deliver(String token, Lane.Event event) {
            subscriptions.deliver(token, event);
        }

        @Override
        public void gap(LinkKey key) {
            processor.sinkFor(key).gap();
        }
    }
}
