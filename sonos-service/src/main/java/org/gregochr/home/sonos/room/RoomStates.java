package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
/**
 * The state assembler: keeps what each player last reported, the topology, the favourites and the models, builds the
 * catalogue and each room's record from them, and hands every change to the {@link DeviceReports}. Every change goes
 * through one {@link StateLock}, so two threads cannot publish a room's states out of order, and nothing is read
 * from a device while it is held. A state event follows only when a record changes, because the platform compares
 * what it is given with what it has.
 */
public final class RoomStates implements DeviceListener {

    /**
     * The catalogue and the topology it was built from, published together so a reader never joins a catalogue with
     * a newer topology.
     *
     * @param catalogue the catalogue
     * @param topology the topology it was built from, or null before the first
     */
    public record Published(Catalogue catalogue, Topology topology) {
    }

    static final Map<String, String> CATALOGUE_CHANGED = Map.of("name", "catalogue-changed");

    private final SonosTransport transport;
    private final DeviceReports reports;
    private final SonosSettings settings;
    private final StateLock lock;
    private final ArtIds artIds;
    private final Set<ResourceId> registered = new HashSet<>();
    private final Map<ResourceId, String> lastIds = new HashMap<>();
    private final CatalogueLog log = new CatalogueLog();
    private final HeardPlayers players = new HeardPlayers(this::own);
    private final Map<PlayerId, Played> played = new HashMap<>();
    private final Map<PlayerId, String> models = new HashMap<>();
    private final FavouritesHeld held;
    /** A topology from a read numbered below this may predate a change that was missed. */
    private long topologyLostAt = Long.MIN_VALUE;
    /** Null until the relay's first status. */
    private String relay;
    private final StateProjector.Lookups lookups;
    private Topology topology;
    private long lastReadSeq = Long.MIN_VALUE;
    private Catalogue published;
    private volatile Published built = new Published(Catalogue.EMPTY, null);

    /**
     * Creates the assembler. Nothing is registered until {@link #start()}.
     *
     * @param transport the speakers, for health and household status
     * @param reports where states and occurrences go
     * @param settings the owner's configuration
     * @param lock the lock every change is made under
     */
    public RoomStates(SonosTransport transport, DeviceReports reports, SonosSettings settings, StateLock lock) {
        this(transport, reports, settings, lock, ArtIds.random(settings.artRules()));
    }

    /**
     * Creates the assembler with art ids of a given key. Nothing is registered until {@link #start()}.
     *
     * @param transport the speakers, for health and household status
     * @param reports where states and occurrences go
     * @param settings the owner's configuration
     * @param lock the lock every change is made under
     * @param artIds makes the ids that stand for art in state and the catalogue
     */
    public RoomStates(SonosTransport transport, DeviceReports reports, SonosSettings settings, StateLock lock,
                      ArtIds artIds) {
        this.transport = transport;
        this.reports = reports;
        this.settings = settings;
        this.lock = lock;
        this.artIds = artIds;
        this.lookups = StateProjector.Lookups.with(artIds);
        this.held = new FavouritesHeld(lock, this::refresh, this::publish);
    }

    /**
     * Reads a room's art and its coordinator together, under the assembler's lock and with no device I/O.
     *
     * @param key the room's key
     * @return the snapshot, or empty if no such room is in the catalogue (unknown, or gone)
     */
    public Optional<RoomArtView> roomArt(ResourceKey key) {
        AtomicReference<RoomArtView> view = new AtomicReference<>();
        lock.run(() -> view.set(ArtViews.of(built.catalogue(), topology, players.parts(), artIds, key)));
        return Optional.ofNullable(view.get());
    }

    /**
     * The volume a room with no cap of its own, or with no key at all, is capped at.
     *
     * @return the global maximum volume
     */
    public int maxVolume() {
        return settings.maxVolume();
    }

    /** Registers {@code household/home} and publishes what is known, which is nothing yet. */
    public void start() {
        lock.run(() -> {
            reports.register(SonosKinds.HOME);
            registered.add(SonosKinds.HOME);
            publish();
        });
    }

    /**
     * The catalogue as last built.
     *
     * @return the catalogue; never null
     */
    public Catalogue catalogue() {
        return built.catalogue();
    }

    /**
     * The catalogue and the topology it was built from, read once, for a caller that needs both to agree (the
     * members of a group and each one's cap).
     *
     * @return the pair; never null
     */
    public Published published() {
        return built;
    }

    /**
     * The body of {@code GET /v1/catalogue}, served from memory: it never causes speaker traffic.
     *
     * @return the body
     */
    public CatalogueBody catalogueBody() {
        Published read = built;
        return CatalogueBody.of(read.catalogue(), read.topology());
    }

    /**
     * Tells whether a player's output is fixed, as last reported.
     *
     * @param player the player
     * @return true only if it is known to be fixed
     */
    public boolean fixedVolume(PlayerId player) {
        return Boolean.TRUE.equals(players.of(player).fixedVolume());
    }

    /**
     * A player's volume as last reported, which may lag the speaker: a level to tolerate in a report, never a base to
     * ramp from.
     *
     * @param player the player
     * @return the level, or empty if none has been reported
     */
    public OptionalInt volumeOf(PlayerId player) {
        Integer volume = players.of(player).volume();
        return volume == null ? OptionalInt.empty() : OptionalInt.of(volume);
    }

    /**
     * Records the state of the radio relay, shown in {@code household/home}.
     *
     * @param status {@code on}, {@code off} or {@code unreachable}
     */
    public void relayStatus(String status) {
        lock.run(() -> {
            if (!status.equals(relay)) {
                relay = status;
                publish();
            }
        });
    }

    /**
     * Records the own URI of a favourite the relay has taken a room with, so that its relay address still maps to it
     * if the favourite is deleted or edited.
     *
     * @param favouriteId the favourite's hashed id
     * @param uri the favourite's own URI
     */
    public void relayHolds(String favouriteId, String uri) {
        lock.run(() -> {
            lookups.relayHeld().keep(favouriteId, uri, uri);
            publish();
        });
    }

    /**
     * Applies a topology a command has just read itself, so every affected room's state is published before the
     * command succeeds. The same read reaches the listener path too, which does nothing new with it.
     *
     * @param read the topology read
     */
    public void applyTopology(Topology read) {
        topologyChanged(read);
    }

    /**
     * Records that a favourite was played on a coordinator, so its rooms show the favourite while the coordinator
     * stays loaded with that URI.
     *
     * @param coordinator the coordinator
     * @param alias the favourite's key
     * @param uri the media URI that was played (the favourite's own, even when it was queued)
     */
    public void playedFavourite(PlayerId coordinator, String alias, String uri) {
        lock.run(() -> {
            // a send the speaker resolved to another address than was noted before it
            players.sent().sent(MediaUris.key(uri), null, alias);
            played.put(coordinator, new Played(alias, null, uri));
            publish();
        });
    }

    /**
     * Records that a stream was played on a coordinator, so its rooms show the stream's title while the coordinator
     * stays loaded with that URI. The URI itself is never shown.
     *
     * @param coordinator the coordinator
     * @param title the caller's title
     * @param uri the media URI that was played (the favourite's own, even when it was queued)
     */
    public void playedStream(PlayerId coordinator, String title, String uri) {
        lock.run(() -> {
            players.sent().sent(MediaUris.key(uri), title, null);
            played.put(coordinator, new Played(null, title, uri));
            publish();
        });
    }

    /**
     * Notes what an address is about to be sent as, before anything is sent: it may be loaded on any player from
     * then on, whatever the play answers, and nothing noted is ever taken back.
     *
     * @param uri the address, a favourite's own and not the relay's; only a digest of it is kept
     * @param title a stream's title, or null
     * @param alias a favourite's key, or null
     */
    public void sending(String uri, String title, String alias) {
        lock.run(() -> {
            String key = MediaUris.key(uri);
            players.sent().sent(key, title, alias);
            // what no player is loaded with changes nothing that is shown
            if (players.loads(key)) {
                publish();
            }
        });
    }

    @Override
    public void topologyChanged(Topology newTopology) {
        lock.run(() -> {
            if (newTopology.readSeq() < lastReadSeq) {
                return;
            }
            lastReadSeq = newTopology.readSeq();
            if (topology != null) {
                players.left(topology, newTopology);
            }
            topology = newTopology;
            refresh();
        });
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        lock.run(() -> {
            players.reported(player, report);
            publish();
        });
    }

    @Override
    public void oldPlayerReport(PlayerId player, PlayerReport report) {
        lock.run(() -> {
            players.reportedOld(player, report);
            publish();
        });
    }

    @Override
    public void playerRead(PlayerId player, EventService service, PlayerReport report) {
        lock.run(() -> {
            players.read(player, service, report);
            publish();
        });
    }

    @Override
    public void sourceLost(PlayerId player, EventService service) {
        lock.run(() -> {
            players.lost(player, service);
            publish();
        });
    }

    @Override
    public void statusChanged(PlayerId player) {
        lock.run(() -> {
            var status = transport.status(player);
            if (status.reachable().said() && !status.usable()) {
                players.unheard(player);
            }
            publish();
        });
    }

    /** All that was lost at once is published once. */
    @Override
    public void lost(Losses losses) {
        lock.run(() -> {
            losses.players().forEach(source -> players.lost(source.player(), source.service()));
            if (losses.topology()) {
                topologyLostAt = Long.MAX_VALUE;
            }
            if (losses.favourites()) {
                held.missed();
            }
            publish();
        });
    }

    @Override
    public void topologyLost(long readSeq) {
        lock.run(() -> {
            topologyLostAt = readSeq;
            publish();
        });
    }

    @Override
    public void favouritesLost() {
        held.lost();
    }

    @Override
    public void lossesTakenIn() {
        lock.run(this::publish);
    }

    @Override
    public void householdChanged() {
        lock.run(this::refresh);
    }

    /**
     * Whether the favourites have been read, however few there are.
     *
     * @return true once a list has been loaded
     */
    public boolean favouritesKnown() {
        return held.known();
    }

    /**
     * Takes a newly read list of favourites, read while what was heard of them was certain.
     *
     * @param loaded the favourites
     */
    public void favouritesLoaded(List<Favourite> loaded) {
        held.loaded(loaded);
    }

    /**
     * The list of favourites held, which a read of them gives its result to.
     *
     * @return what is held
     */
    public FavouritesHeld favourites() {
        return held;
    }

    /**
     * Takes a player's model, read once from its device description.
     *
     * @param player the player
     * @param model the model name
     */
    public void modelRead(PlayerId player, String model) {
        lock.run(() -> {
            models.put(player, model);
            refresh();
        });
    }

    private void refresh() {
        Catalogue previous = built.catalogue();
        Catalogue next = CatalogueBuilder.build(new CatalogueBuilder.Inputs(topology, held.list(), Map.copyOf(models),
            transport.household(), previous, artIds), settings);
        log.renames(published, next);
        next.rooms().forEach(room -> {
            if (!registered.contains(room.resource())) {
                reports.register(room.resource());
                registered.add(room.resource());
            }
            lastIds.put(room.resource(), room.id());
        });
        // A reader that finds a room in the catalogue must find its live state, and one that no longer finds a room
        // there must not still be told it is live: the live rooms' states first, then the catalogue, then the gone
        // states and the household, then the occurrence that tells clients to read the catalogue.
        publishRooms(next);
        built = new Published(next, topology);
        publishGoneAndHome(next);
        log.unresolved(next);
        if (!next.equals(published)) {
            published = next;
            reports.occurrence(SonosKinds.HOME, CATALOGUE_CHANGED);
        }
    }

    private void publish() {
        Catalogue current = built.catalogue();
        publishRooms(current);
        publishGoneAndHome(current);
    }

    /**
     * Whether the list held may be stood by: what has been told says so, and no loss of it is counted as the report
     * is made (ADR-0045).
     */
    private boolean listStoodBy() {
        return held.current() && !transport.countedLost(EventService.CONTENT_DIRECTORY);
    }

    /** As {@link #listStoodBy}, the other way about, for the grouping. */
    private boolean groupingUncertain() {
        return lastReadSeq < topologyLostAt || transport.countedLost(EventService.ZONE_GROUP_TOPOLOGY);
    }

    private void publishRooms(Catalogue current) {
        for (Catalogue.RoomEntry room : current.rooms()) {
            // read once each, so what a report says of them and what it stands by cannot disagree
            var status = transport.status(room.player());
            PlayerId coordinator = StateProjector.coordinatorOf(room, topology);
            var leader = coordinator.equals(room.player()) ? status : transport.status(coordinator);
            // as the status, looked at once for this report: what is counted lost and not yet told is not stood by
            var parts = players.partsNow(transport::countedLost, room.player(), coordinator);
            reports.report(room.resource(), StateProjector.room(room,
                new StateProjector.View(current, topology, parts, played, players.sent(),
                    listStoodBy(), groupingUncertain()), status, leader,
                lookups));
        }
    }

    private String own(String uri) {
        return lookups.own(uri, built.catalogue());
    }

    private void publishGoneAndHome(Catalogue current) {
        Set<ResourceId> live = new HashSet<>();
        current.rooms().forEach(room -> live.add(room.resource()));
        for (ResourceId resource : registered) {
            if (!SonosKinds.HOME.equals(resource) && !live.contains(resource)) {
                reports.report(resource, GoneState.of(lastIds.get(resource)));
            }
        }
        var players = topology == null ? null
            : topology.players().stream().map(player -> transport.status(player.id())).toList();
        // what is read live first and the doubt looked at after it: a loss counted in between is then seen
        var household = transport.household();
        reports.report(SonosKinds.HOME,
            StateProjector.home(current, household, players, relay, listStoodBy(), groupingUncertain()));
    }
}
