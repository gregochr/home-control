package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteIds;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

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
    private static final Logger LOG = LoggerFactory.getLogger(RoomStates.class);

    private final SonosTransport transport;
    private final DeviceReports reports;
    private final SonosSettings settings;
    private final StateLock lock;
    private final ArtIds artIds;
    private final Set<ResourceId> registered = new HashSet<>();
    private final Map<ResourceId, String> lastIds = new HashMap<>();
    private final Set<String> warned = new HashSet<>();
    private final Map<PlayerId, PlayerParts> parts = new ConcurrentHashMap<>();
    private final Map<PlayerId, Played> played = new HashMap<>();
    private final Map<PlayerId, String> models = new HashMap<>();
    private volatile List<Favourite> favourites = List.of();
    private volatile boolean favouritesKnown;
    private String relay = "off";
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
    }

    /**
     * Reads a room's art and its coordinator together, under the assembler's lock and with no device I/O.
     *
     * @param key the room's key
     * @return the snapshot, or empty if no such room is in the catalogue (unknown, or gone)
     */
    public Optional<RoomArtView> roomArt(ResourceKey key) {
        AtomicReference<RoomArtView> view = new AtomicReference<>();
        lock.run(() -> view.set(ArtViews.of(built.catalogue(), topology, parts, artIds, key)));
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
        return Boolean.TRUE.equals(parts.getOrDefault(player, PlayerParts.EMPTY).fixedVolume());
    }

    /**
     * Whether a player's group is shown playing: its coordinator last reported playing, or on the way to it.
     *
     * @param player any player of the group
     * @return true if it is
     */
    public boolean showsPlaying(PlayerId player) {
        return Showing.playing(built.topology(), parts, player);
    }

    /**
     * A player's volume as last reported, which may lag the speaker: a level to tolerate in a report, never a base to
     * ramp from.
     *
     * @param player the player
     * @return the level, or empty if none has been reported
     */
    public OptionalInt volumeOf(PlayerId player) {
        Integer volume = parts.getOrDefault(player, PlayerParts.EMPTY).volume();
        return volume == null ? OptionalInt.empty() : OptionalInt.of(volume);
    }

    /**
     * Records the state of the radio relay, shown in {@code household/home}.
     *
     * @param status {@code on}, {@code off} or {@code unreachable}
     */
    public void relayStatus(String status) {
        lock.run(() -> {
            if (!relay.equals(status)) {
                relay = status;
                publish();
            }
        });
    }

    /**
     * The favourite as the last browse listed it, if it is listed at this URI.
     *
     * @param favouriteId the favourite's hashed id
     * @param uri its own URI
     * @return the favourite, or empty
     */
    public Optional<Favourite> listed(String favouriteId, String uri) {
        return favourites.stream().filter(found -> FavouriteIds.of(found.id()).equals(favouriteId)
            && uri.equals(found.uri())).findFirst();
    }

    /**
     * The first listed favourite of a station, for the title and picture a play of the station by its number borrows.
     *
     * @param number the station's number
     * @return the favourite, or empty if the household has none of it
     */
    public Optional<Favourite> favouriteOfStation(String number) {
        return favourites.stream().filter(found -> GlobalPlayer.read(found.uri())
            .filter(item -> item.id().equals(number)).isPresent()).findFirst();
    }

    /**
     * Records that a station was played by its number on a coordinator, so that its rooms name no favourite while the
     * coordinator stays loaded with it.
     *
     * @param coordinator the coordinator
     * @param uri the address that was played
     * @param relayed whether the player was given the relay's address in its place
     */
    public void playedStation(PlayerId coordinator, String uri, boolean relayed) {
        lock.run(() -> {
            played.put(coordinator, new Played(null, null, uri, true, relayed));
            publish();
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
            played.put(coordinator, new Played(null, title, uri));
            publish();
        });
    }

    @Override
    public void topologyChanged(Topology newTopology) {
        lock.run(() -> {
            if (newTopology.readSeq() < lastReadSeq) {
                return;
            }
            lastReadSeq = newTopology.readSeq();
            topology = newTopology;
            refresh();
        });
    }

    @Override
    public void playerReport(PlayerId player, PlayerReport report) {
        lock.run(() -> {
            String before = parts.getOrDefault(player, PlayerParts.EMPTY).mediaUri();
            played.computeIfPresent(player,
                (key, mark) -> mark.stationLeft(before, report.avTransportUri()) ? null : mark);
            parts.compute(player, (key, old) -> (old == null ? PlayerParts.EMPTY : old).merge(report));
            publish();
        });
    }

    @Override
    public void statusChanged(PlayerId player) {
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
        return favouritesKnown;
    }

    /**
     * Takes a newly read list of favourites.
     *
     * @param loaded the favourites
     */
    public void favouritesLoaded(List<Favourite> loaded) {
        lock.run(() -> {
            favourites = List.copyOf(loaded);
            favouritesKnown = true;
            refresh();
        });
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
        Catalogue next = CatalogueBuilder.build(new CatalogueBuilder.Inputs(topology, favourites, Map.copyOf(models),
            transport.household(), previous, artIds), settings);
        if (published != null) {
            CatalogueDiff.renames(published, next).forEach(rename -> LOG.info(
                "key changed kind={} from={} to={}", rename.kind(), rename.from(), rename.to()));
        }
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
        warnAboutUnresolved(next);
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

    private void publishRooms(Catalogue current) {
        for (Catalogue.RoomEntry room : current.rooms()) {
            PlayerStatus status = transport.status(room.player());
            reports.report(room.resource(), StateProjector.room(room, current, topology, parts, played, status,
                lookups));
        }
    }

    private void publishGoneAndHome(Catalogue current) {
        boolean anyUsable = false;
        boolean apiDisabled = false;
        for (Player player : topology == null ? List.<Player>of() : topology.players()) {
            PlayerStatus status = transport.status(player.id());
            anyUsable |= status.usable();
            apiDisabled |= status.apiDisabled();
        }
        Set<ResourceId> live = new HashSet<>();
        current.rooms().forEach(room -> live.add(room.resource()));
        for (ResourceId resource : registered) {
            if (!SonosKinds.HOME.equals(resource) && !live.contains(resource)) {
                reports.report(resource, GoneState.of(lastIds.get(resource)));
            }
        }
        HouseholdStatus household = transport.household();
        reports.report(SonosKinds.HOME, StateProjector.home(current, household, anyUsable, apiDisabled,
            relay));
    }

    private void warnAboutUnresolved(Catalogue next) {
        for (Catalogue.Unresolved entry : next.unresolved()) {
            if (warned.add(entry.label() + " " + entry.reason())) {
                LOG.warn("No usable key kind={} id={} reason={}", entry.kind(), entry.id(), entry.reason());
            }
        }
    }
}
