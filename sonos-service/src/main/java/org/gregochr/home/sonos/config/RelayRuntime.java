package org.gregochr.home.sonos.config;

import java.io.IOException;
import java.net.InetAddress;
import java.security.GeneralSecurityException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.relay.KnownSpeakers;
import org.gregochr.home.sonos.relay.RelayServer;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.Station;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Stations;
import org.gregochr.home.sonos.relay.Upstream;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.SonosSettings;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The relay's sockets and threads: the upstream, the stations and the server the speakers connect to. If any of them
 * cannot be made the relay stays off, with one warning, and the service starts as usual (docs/STEP-11.md 3.5).
 */
final class RelayRuntime {

    private static final Logger LOG = LoggerFactory.getLogger(RelayRuntime.class);

    private final Optional<RelayNetwork> network;
    private final SonosSettings settings;
    private final SonosTransport transport;
    private final LongSupplier ticker;
    private Upstream upstream;
    private volatile Stations stations;
    private RelayServer server;

    private final KnownSpeakers known;

    RelayRuntime(Optional<RelayNetwork> network, SonosSettings settings, SonosTransport transport,
                 LongSupplier ticker) {
        this.network = network;
        this.settings = settings;
        this.transport = transport;
        this.ticker = ticker;
        this.known = new KnownSpeakers(this::speakers, this::look, new ClockWaiter());
    }

    /** A station for an address. The directory asks only once the relay is on. */
    RelayStation create(StationAddress address) {
        return Objects.requireNonNull(stations, "the relay is off").create(address);
    }

    /** Opens the relay and switches the directory on, if it is enabled and can be. */
    synchronized void start(RelayDirectory directory) {
        if (!settings.relayEnabled() || network.isEmpty()) {
            return;
        }
        RelayNetwork net = network.get();
        if (!net.certificateFetchesAreOff().getAsBoolean()) {
            LOG.warn("The radio relay is off: a JDK setting lets a certificate cause a fetch");
            return;
        }
        try {
            upstream = net.upstream().open();
        } catch (GeneralSecurityException | IllegalStateException e) {
            LOG.warn("The radio relay is off: TLS could not be set up ({})", e.getClass().getSimpleName());
            return;
        }
        stations = new Stations(upstream, ticker, new ClockWaiter());
        server = new RelayServer(net.bind().apply(settings.relayPort()), known,
            path -> RelayUris.keyOfPath(path).flatMap(key -> served(directory, key)), ticker);
        try {
            server.start();
        } catch (IOException e) {
            LOG.warn("The radio relay is off: its port {} could not be opened", settings.relayPort());
            close();
            return;
        }
        directory.switchOn();
    }

    /** The port the server listens on. */
    synchronized int port() {
        return server.port();
    }

    /**
     * What hears of each household, so that a speaker is remembered however short its stay. It only takes notes.
     *
     * @return the listener
     */
    DeviceListener listener() {
        return new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
                known.household(topology.speakers());
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
                // Only who is in the household matters here.
            }

            @Override
            public void favouritesChanged() {
                // Only who is in the household matters here.
            }

            @Override
            public void statusChanged(PlayerId player) {
                // Only who is in the household matters here.
            }

            @Override
            public void householdChanged() {
                // Only who is in the household matters here.
            }
        };
    }

    private Set<InetAddress> speakers() {
        return transport.topology().map(Topology::speakers).orElse(Set.of());
    }

    /** A speaker nobody knows has connected: the household is read again, in case it has just joined. */
    private void look() {
        transport.topology().flatMap(topology -> topology.players().stream().findFirst())
            .ifPresent(player -> transport.refresh(player.id(), EventService.ZONE_GROUP_TOPOLOGY));
    }

    private static Optional<Station> served(RelayDirectory directory, RelayKey key) {
        return directory.served(key).filter(Station.class::isInstance).map(Station.class::cast);
    }

    /** Stops the server, the stations and the upstream. */
    synchronized void close() {
        if (server != null) {
            server.close();
            server = null;
        }
        if (stations != null) {
            stations.close();
        }
        if (upstream instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                LOG.warn("The radio relay's upstream did not close cleanly ({})", e.getClass().getSimpleName());
            }
        }
        upstream = null;
    }
}
