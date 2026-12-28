package org.gregochr.home.sonos.room;

import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;

/**
 * What the relay knows of each station: the address it was learned from, its verdict, and for how long it is left
 * alone (docs/STEP-11.md 3.2 and 3.5). Also whether the relay works at all: off, or unreachable because no speaker
 * has ever connected. Kept in memory only. Every method is quick and does no input or output.
 *
 * <p>A station is kept by its own identity ({@link StationId}), which the favourites of one Global Player station
 * share, so that one learned from any of them is ready for the others, and a verdict on it is a verdict for them all.
 * The address a speaker is given still names the favourite and its version ({@link RelayKey}), which is what it is
 * given back. Where a method takes a favourite's id, the station is the one that favourite is listed with.
 */
public final class RelayDirectory {

    /** How long an unsuitable station is not tried again. */
    static final Duration UNSUITABLE_FOR = Duration.ofHours(24);
    /** How long after a verdict that did not come before a station is tried again. */
    static final Duration LEARN_AGAIN = Duration.ofMinutes(5);
    /** The misses, with no speaker ever connected, after which the relay is unreachable, and for how long. */
    static final int MISSES_MOST = 3;
    static final Duration UNREACHABLE_FOR = Duration.ofHours(1);

    /** A station that can be played through the relay now. */
    public record Known(RelayStation station, String favouriteUri, String relayUri) {

        @Override
        public String toString() {
            return "Known[redacted]";
        }
    }

    private enum Phase {
        JUDGING, SUITABLE, PENDING, UNSUITABLE
    }

    private static final class Entry {
        private boolean stale;
        /** The URI of the favourite it was learned from, and below it that favourite's key. */
        private final String favouriteUri;
        private final RelayKey key;
        private final StationAddress address;
        private final RelayStation station;
        private Phase phase = Phase.JUDGING;
        private Deadline notBefore;

        private Entry(String favouriteId, String favouriteUri, StationAddress address, RelayStation station) {
            this.key = RelayKey.of(favouriteId, favouriteUri);
            this.favouriteUri = favouriteUri;
            this.address = address;
            this.station = station;
        }
    }

    /**
     * The copy of a favourite kept from when the relay took a room with it.
     *
     * @param alias the favourite's key at the time, or null
     * @param favourite the favourite as the browse listed it
     */
    public record Held(String alias, Favourite favourite) {

        @Override
        public String toString() {
            return "Held[alias=" + alias + "]";
        }
    }

    private final LongSupplier ticker;
    private final Function<StationAddress, RelayStation> stations;
    private final Supplier<Optional<InetAddress>> advertised;
    private final int port;
    private final Map<StationId, Entry> entries = new HashMap<>();
    /** The station of each favourite version that an address may name. */
    private final KeptVersions<StationId> identities = new KeptVersions<>();
    /** The URI of each listed favourite, by its hashed id. */
    private Map<String, String> listed = Map.of();
    private Supplier<Set<RelayKey>> inUse = Set::of;
    private final QuietSpells spells;
    private final KeptVersions<Held> held = new KeptVersions<>();
    private final StationTitles titles = new StationTitles();
    private boolean on;
    private final Reachability reachability;

    /**
     * Creates the directory, switched off.
     *
     * @param ticker the monotonic source
     * @param stations makes a station for an address; it opens nothing
     * @param advertised the address speakers reach this service at
     * @param port the relay port
     */
    public RelayDirectory(LongSupplier ticker, Function<StationAddress, RelayStation> stations,
                          Supplier<Optional<InetAddress>> advertised, int port) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.advertised = Objects.requireNonNull(advertised, "advertised");
        this.port = port;
        this.spells = new QuietSpells(ticker);
        this.reachability = new Reachability(ticker);
    }

    /**
     * Says how to tell which names rooms are on, or have been offered or given and may still be starting: neither
     * they nor the copies kept for them are forgotten. Asked with this directory's monitor held, so it must not
     * call back into it.
     *
     * @param names the names in use now
     */
    public synchronized void inUse(Supplier<Set<RelayKey>> names) {
        inUse = Objects.requireNonNull(names, "names");
    }

    /**
     * Takes the favourites as they are listed now, so that each is known by the station it plays, learned or not.
     *
     * @param favourites the favourites
     */
    public synchronized void listed(List<Catalogue.FavouriteEntry> favourites) {
        Map<String, String> uris = new HashMap<>();
        favourites.stream().filter(favourite -> favourite.uri() != null).forEach(favourite -> {
            uris.put(favourite.id(), favourite.uri());
            note(favourite.id(), favourite.uri());
        });
        listed = uris;
    }

    /**
     * The station an address names; an address nothing is known of names its favourite's own.
     *
     * @param key what the address names
     * @return the station's identity
     */
    public synchronized StationId stationOf(RelayKey key) {
        return identities.get(key).orElseGet(() -> StationIds.of(key.favouriteId(), null));
    }

    /**
     * The identity of the station a favourite plays, from its own URI.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @return the identity
     */
    public StationId identity(String favouriteId, String favouriteUri) {
        return StationIds.of(favouriteId, favouriteUri);
    }

    /**
     * What a note about a favourite's station is kept under ({@link StationIds#noteKey}).
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @return the key of the note
     */
    public NoteKey noteKey(String favouriteId, String favouriteUri) {
        return StationIds.noteKey(favouriteId, favouriteUri);
    }

    /** Switches the relay on, once its server listens. */
    public synchronized void switchOn() {
        on = true;
    }

    /**
     * The relay's state, for {@code household/home}.
     *
     * @return {@code on}, {@code off} or {@code unreachable}
     */
    public synchronized String status() {
        if (!on) {
            return "off";
        }
        return reachability.unreachable() ? "unreachable" : "on";
    }

    /**
     * The station of a favourite, if it can be given to a speaker now, at an address that names this favourite.
     *
     * @param favouriteId the favourite's hashed id
     * @return the station and both addresses, or empty
     */
    public Optional<Known> offer(String favouriteId) {
        return offer(favouriteId, name -> { });
    }

    /**
     * {@link #offer(String)}, telling the caller the name it is offered under while the directory is still held, so
     * that no other room's failure can take the station away between the offer and the note of it.
     *
     * @param favouriteId the favourite's hashed id
     * @param claim told the name; it must not call back into the directory
     * @return the station and both addresses, or empty
     */
    public Optional<Known> offer(String favouriteId, Consumer<RelayKey> claim) {
        Optional<InetAddress> host = advertised.get();
        synchronized (this) {
            StationId station = stationOfFavourite(favouriteId);
            Entry entry = entries.get(station);
            if (!on || reachability.unreachable() || host.isEmpty() || entry == null || entry.phase != Phase.SUITABLE
                    || entry.stale || waiting(entry)) {
                return Optional.empty();
            }
            // A shared station is offered under the favourite that asks; another only at the version it was learned.
            String uri = station.shared() ? currentUri(favouriteId) : entry.favouriteUri;
            RelayKey key = station.shared() ? RelayKey.of(favouriteId, uri) : entry.key;
            Optional<Known> known = RelayUris.of(host.get(), port, key)
                .map(relay -> new Known(entry.station, uri, relay));
            known.ifPresent(offered -> claim.accept(key));
            return known;
        }
    }

    /**
     * The station of an identity, whatever its standing: the relay goes on serving a station while its rooms move off.
     *
     * @param identity the station's identity
     * @return the station, or empty
     */
    public synchronized Optional<RelayStation> station(StationId identity) {
        return Optional.ofNullable(entries.get(identity)).map(entry -> entry.station);
    }

    /**
     * The station that serves an address: a shared station, whichever favourite or version of one the address names,
     * else the favourite's, if it is still of that version. An address of a version that has been replaced is served no
     * more; connections already open stay on their station.
     *
     * @param key what the address names
     * @return the station, or empty
     */
    public synchronized Optional<RelayStation> served(RelayKey key) {
        return entryFor(key).map(entry -> entry.station);
    }

    /**
     * Tells whether a direct play of a favourite should be read to learn its station.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @return true if nothing usable is known and nothing forbids trying
     */
    public synchronized boolean wantsLearning(String favouriteId, String favouriteUri) {
        if (!on || reachability.unreachable()) {
            return false;
        }
        StationId identity = StationIds.of(favouriteId, favouriteUri);
        Entry entry = entries.get(identity);
        if (entry == null || !sameVersion(identity, entry, favouriteUri)) {
            return true;
        }
        if (entry.stale) {
            // One that has failed twice at its address rests first.
            return !waiting(entry);
        }
        return switch (entry.phase) {
            case JUDGING -> false;
            case SUITABLE -> entry.notBefore != null && !waiting(entry);
            case PENDING, UNSUITABLE -> !waiting(entry);
        };
    }

    /**
     * Takes the address a speaker reported, and makes the station to judge.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @param address the station's address
     * @return the station to judge
     */
    public synchronized RelayStation learn(String favouriteId, String favouriteUri, StationAddress address) {
        note(favouriteId, favouriteUri);
        StationId identity = StationIds.of(favouriteId, favouriteUri);
        if (identity.shared()) {
            // Edited from another service: what was learned under the favourite's own id is served no more.
            entries.remove(new StationId(favouriteId, false));
        }
        Entry known = entries.get(identity);
        if (known != null && known.stale && sameVersion(identity, known, favouriteUri)
                && known.address.equals(address)) {
            // The same station after all: it is judged again, and its listeners stay.
            known.stale = false;
            if (!waiting(known)) {
                // A rest that has passed must not have it learned once more.
                known.notBefore = null;
            }
            known.phase = Phase.JUDGING;
            return known.station;
        }
        RelayStation station = stations.apply(address);
        entries.put(identity, new Entry(favouriteId, favouriteUri, address, station));
        return station;
    }

    /**
     * Takes a station's verdict.
     *
     * @param identity the station's identity
     * @param station the station that was judged; a verdict for one that has been replaced is dropped
     * @param verdict the verdict so far
     */
    public synchronized void judged(StationId identity, RelayStation station, Verdict verdict) {
        current(identity, station).ifPresent(entry -> {
            switch (verdict) {
                case SUITABLE -> entry.phase = Phase.SUITABLE;
                case UNSUITABLE -> leave(entry, Phase.UNSUITABLE, UNSUITABLE_FOR);
                case PENDING -> leave(entry, Phase.PENDING, LEARN_AGAIN);
            }
        });
    }

    /**
     * Leaves a station alone after no good audio: 5 minutes, doubling to 24 hours.
     *
     * @param identity the station's identity
     * @param station the station found silent; nothing is done if another has taken its place
     */
    public synchronized void noAudio(StationId identity, RelayStation station) {
        current(identity, station).filter(entry -> !waiting(entry))
            .ifPresent(entry -> entry.notBefore = spells.next(spellKey(identity, entry)));
    }

    /**
     * Judges a station unsuitable, after too many failed joins.
     *
     * @param identity the station's identity
     * @param station the station judged; nothing is done if another has taken its place
     */
    public synchronized void unsuitable(StationId identity, RelayStation station) {
        current(identity, station).filter(entry -> entry.phase != Phase.UNSUITABLE)
            .ifPresent(entry -> leave(entry, Phase.UNSUITABLE, UNSUITABLE_FOR));
    }

    /**
     * Stops offering a station that rooms are still listening to and learns it again, leaving it to be served: they
     * ride out the cut under the ordinary rule for silence.
     *
     * @param identity the station's identity
     * @param station the station; nothing is done if another has taken its place
     */
    public synchronized void stale(StationId identity, RelayStation station) {
        current(identity, station).ifPresent(entry -> entry.stale = true);
    }

    /**
     * A station gave a play or a move no audio in time: its address may be out of date, so it is no longer offered and
     * the next direct play learns it again. It is never forgotten for this: whoever holds or is being given an address
     * of it goes on being served. A second failure at the same address within a day is the station's own, and it rests,
     * as after silence. A station already stale is not failed again: two rooms saw the same one.
     *
     * @param identity the station's identity
     * @param station the station; nothing is done if another has taken its place
     */
    public synchronized void noAudioInTime(StationId identity, RelayStation station) {
        current(identity, station).filter(entry -> !entry.stale).ifPresent(entry -> {
            if (spells.failedAgain(spellKey(identity, entry), entry.address)) {
                noAudio(identity, station);
            }
            entry.stale = true;
        });
    }

    /**
     * Whether an address is of a station that is no longer offered and that nothing listens to: a paused room on it is
     * better given its favourite's own address.
     *
     * @param key what the address names
     * @return true if it is
     */
    public synchronized boolean idleStale(RelayKey key) {
        return entryFor(key).filter(entry -> entry.stale && !entry.station.listening()).isPresent();
    }

    private static NoteKey spellKey(StationId identity, Entry entry) {
        return identity.shared() ? new NoteKey(identity.value(), "")
            : new NoteKey(entry.key.favouriteId(), entry.key.version());
    }

    /** The identity's entry, if the station is still its station. */
    private Optional<Entry> current(StationId identity, RelayStation station) {
        return Optional.ofNullable(entries.get(identity)).filter(entry -> entry.station == station);
    }

    /** The entry that serves what an address names. */
    private Optional<Entry> entryFor(RelayKey key) {
        StationId identity = stationOf(key);
        return Optional.ofNullable(entries.get(identity))
            .filter(entry -> identity.shared() || entry.key.equals(key));
    }

    /** The station a favourite plays, as listed; a favourite not listed is its own. */
    private StationId stationOfFavourite(String favouriteId) {
        return StationIds.of(favouriteId, listed.get(favouriteId));
    }

    /** The URI a shared station is offered at: a number's own, else the favourite's as listed. */
    private String currentUri(String favouriteId) {
        return GlobalPlayer.isNumber(favouriteId) ? GlobalPlayer.uri(favouriteId) : listed.get(favouriteId);
    }

    private void note(String favouriteId, String favouriteUri) {
        Set<RelayKey> wanted = inUse.get();
        identities.keep(RelayKey.of(favouriteId, favouriteUri), StationIds.of(favouriteId, favouriteUri),
            wanted::contains);
    }

    /** Whether what was learned still holds for this URI: a shared station is the same whatever its URI says. */
    private static boolean sameVersion(StationId identity, Entry entry, String favouriteUri) {
        return identity.shared() || entry.favouriteUri.equals(favouriteUri);
    }

    /**
     * Tells whether an address can still be served: its version is the one known, and not judged unsuitable.
     *
     * @param key what the address names
     * @return true if it can
     */
    public synchronized boolean servable(RelayKey key) {
        return entryFor(key).filter(entry -> entry.phase != Phase.UNSUITABLE).isPresent();
    }

    /**
     * What each station played by its number was called when it was loaded.
     *
     * @return the titles
     */
    public StationTitles titles() {
        return titles;
    }

    /**
     * Keeps a version's copy for as long as rooms may hold its relay address.
     *
     * @param key the favourite and its version
     * @param copy the favourite
     */
    public synchronized void hold(RelayKey key, Held copy) {
        held.keep(key, copy, inUse.get()::contains);
    }

    /**
     * The copy kept of a version.
     *
     * @param key the favourite and its version
     * @return the copy, or empty if the relay took no room with it since start-up, or it is no longer kept
     */
    public synchronized Optional<Held> copyHeld(RelayKey key) {
        return held.get(key);
    }

    /**
     * A speaker did not connect after it was given a relay address.
     *
     * @return true if that made the relay unreachable
     */
    public synchronized boolean missed() {
        return reachability.missed();
    }

    /** A speaker connected. */
    public synchronized void connected() {
        reachability.connected();
    }

    private void leave(Entry entry, Phase phase, Duration time) {
        entry.phase = phase;
        entry.notBefore = Deadline.after(ticker, time);
    }

    private static boolean waiting(Entry entry) {
        return entry.notBefore != null && !entry.notBefore.hasPassed();
    }

    @Override
    public synchronized String toString() {
        return "RelayDirectory[stations=" + entries.size() + "]";
    }

    /**
     * Whether any of these speakers has connected since a move, to the station it was given or to the one served now.
     *
     * @param given the station the room was given
     * @param key the key it is served under
     * @param speakers the speakers asked about
     * @param since the moment of the move, on the service's ticker
     * @return true if one has
     */
    public boolean anyConnected(RelayStation given, RelayKey key, Set<InetAddress> speakers, long since) {
        return Stream.concat(Stream.of(given), served(key).stream())
            .anyMatch(station -> speakers.stream().anyMatch(speaker -> station.connectedSince(speaker, since)));
    }
}
