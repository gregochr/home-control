package org.gregochr.home.sonos.room;

import java.net.InetAddress;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;

/**
 * What the relay knows of each favourite's station: the address it was learned from, its verdict, and for how long it
 * is left alone (docs/STEP-11.md 3.2 and 3.5). Also whether the relay works at all: off, or unreachable because no
 * speaker has ever connected. Kept in memory only. Every method is quick and does no input or output.
 */
public final class RelayDirectory {

    /** How long an unsuitable station is not tried again. */
    static final Duration UNSUITABLE_FOR = Duration.ofHours(24);
    /** The first time a station with no good audio is left alone; it doubles each time, up to the most. */
    static final Duration QUIET_FIRST = Duration.ofMinutes(5);
    static final Duration QUIET_MOST = Duration.ofHours(24);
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

    /** How often a station has had no good audio, and until when that is remembered. */
    private record Strikes(int count, Deadline forgetAt) {
    }

    private final LongSupplier ticker;
    private final Function<StationAddress, RelayStation> stations;
    private final Supplier<Optional<InetAddress>> advertised;
    private final int port;
    private final Map<String, Entry> entries = new HashMap<>();
    private final KeptVersions<Strikes> strikes = new KeptVersions<>();
    private final KeptVersions<Held> held = new KeptVersions<>();
    private boolean on;
    private boolean everConnected;
    private int misses;
    private Deadline unreachableUntil;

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
        return unreachable() ? "unreachable" : "on";
    }

    /**
     * The station of a favourite, if it can be given to a speaker now.
     *
     * @param favouriteId the favourite's hashed id
     * @return the station and both addresses, or empty
     */
    public Optional<Known> offer(String favouriteId) {
        Optional<InetAddress> host = advertised.get();
        synchronized (this) {
            Entry entry = entries.get(favouriteId);
            if (!on || unreachable() || host.isEmpty() || entry == null || entry.phase != Phase.SUITABLE || entry.stale
                    || waiting(entry)) {
                return Optional.empty();
            }
            return RelayUris.of(host.get(), port, entry.key)
                .map(relay -> new Known(entry.station, entry.favouriteUri, relay));
        }
    }

    /**
     * The station of a favourite, whatever its standing: the relay goes on serving a station while its rooms move off.
     *
     * @param favouriteId the favourite's hashed id
     * @return the station, or empty
     */
    public synchronized Optional<RelayStation> station(String favouriteId) {
        return Optional.ofNullable(entries.get(favouriteId)).map(entry -> entry.station);
    }

    /**
     * The station that serves an address: the favourite's, if it is still of that version. An address of a version that
     * has been replaced is served no more; connections already open stay on their station.
     *
     * @param key what the address names
     * @return the station, or empty
     */
    public synchronized Optional<RelayStation> served(RelayKey key) {
        return Optional.ofNullable(entries.get(key.favouriteId())).filter(entry -> entry.key.equals(key))
            .map(entry -> entry.station);
    }

    /**
     * Tells whether a direct play of a favourite should be read to learn its station.
     *
     * @param favouriteId the favourite's hashed id
     * @param favouriteUri the favourite's own URI
     * @return true if nothing usable is known and nothing forbids trying
     */
    public synchronized boolean wantsLearning(String favouriteId, String favouriteUri) {
        if (!on || unreachable()) {
            return false;
        }
        Entry entry = entries.get(favouriteId);
        if (entry == null || entry.stale || !entry.favouriteUri.equals(favouriteUri)) {
            return true;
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
        Entry known = entries.get(favouriteId);
        if (known != null && known.stale && known.favouriteUri.equals(favouriteUri) && known.address.equals(address)) {
            // The same station after all: it is judged again, and its listeners stay.
            known.stale = false;
            known.phase = Phase.JUDGING;
            return known.station;
        }
        RelayStation station = stations.apply(address);
        entries.put(favouriteId, new Entry(favouriteId, favouriteUri, address, station));
        return station;
    }

    /**
     * Takes a station's verdict.
     *
     * @param favouriteId the favourite's hashed id
     * @param station the station that was judged; a verdict for one that has been replaced is dropped
     * @param verdict the verdict so far
     */
    public synchronized void judged(String favouriteId, RelayStation station, Verdict verdict) {
        Entry entry = entries.get(favouriteId);
        if (entry == null || entry.station != station) {
            return;
        }
        switch (verdict) {
            case SUITABLE -> entry.phase = Phase.SUITABLE;
            case UNSUITABLE -> leave(entry, Phase.UNSUITABLE, UNSUITABLE_FOR);
            case PENDING -> leave(entry, Phase.PENDING, LEARN_AGAIN);
        }
    }

    /**
     * Leaves a station alone after no good audio: 5 minutes, doubling to 24 hours.
     *
     * @param favouriteId the favourite's hashed id
     * @param station the station found silent; nothing is done if another has taken its place
     */
    public synchronized void noAudio(String favouriteId, RelayStation station) {
        current(favouriteId, station).filter(entry -> !waiting(entry)).ifPresent(entry -> {
            Strikes before = strikes.get(entry.key).orElse(null);
            int count = before == null || before.forgetAt().hasPassed() ? 0 : before.count();
            Duration quiet = QUIET_FIRST.multipliedBy(1L << Math.min(count, 16));
            Duration bounded = quiet.compareTo(QUIET_MOST) > 0 ? QUIET_MOST : quiet;
            strikes.keep(entry.key, new Strikes(count + 1, Deadline.after(ticker, bounded.plus(QUIET_MOST))));
            entry.notBefore = Deadline.after(ticker, bounded);
        });
    }

    /**
     * Judges a station unsuitable, after too many failed joins.
     *
     * @param favouriteId the favourite's hashed id
     * @param station the station judged; nothing is done if another has taken its place
     */
    public synchronized void unsuitable(String favouriteId, RelayStation station) {
        current(favouriteId, station).filter(entry -> entry.phase != Phase.UNSUITABLE)
            .ifPresent(entry -> leave(entry, Phase.UNSUITABLE, UNSUITABLE_FOR));
    }

    /**
     * Forgets a station nothing is listening to, so that the next direct play learns its address again.
     *
     * @param favouriteId the favourite's hashed id
     * @param station the station to forget; nothing is done if another has taken its place
     */
    public synchronized void forget(String favouriteId, RelayStation station) {
        current(favouriteId, station).ifPresent(entry -> entries.remove(favouriteId));
    }

    /**
     * Stops offering a station that rooms are still listening to and learns it again, leaving it to be served: they
     * ride out the cut under the ordinary rule for silence.
     *
     * @param favouriteId the favourite's hashed id
     * @param station the station; nothing is done if another has taken its place
     */
    public synchronized void stale(String favouriteId, RelayStation station) {
        current(favouriteId, station).ifPresent(entry -> entry.stale = true);
    }

    /** The favourite's entry, if the station is still its station. */
    private Optional<Entry> current(String favouriteId, RelayStation station) {
        return Optional.ofNullable(entries.get(favouriteId)).filter(entry -> entry.station == station);
    }

    /**
     * Tells whether an address can still be served: its version is the one known, and not judged unsuitable.
     *
     * @param key what the address names
     * @return true if it can
     */
    public synchronized boolean servable(RelayKey key) {
        Entry entry = entries.get(key.favouriteId());
        return entry != null && entry.key.equals(key) && entry.phase != Phase.UNSUITABLE;
    }

    /**
     * Keeps a version's copy for as long as rooms may hold its relay address.
     *
     * @param key the favourite and its version
     * @param copy the favourite
     */
    public synchronized void hold(RelayKey key, Held copy) {
        held.keep(key, copy);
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
        if (everConnected) {
            return false;
        }
        misses++;
        if (misses < MISSES_MOST) {
            return false;
        }
        misses = 0;
        unreachableUntil = Deadline.after(ticker, UNREACHABLE_FOR);
        return true;
    }

    /** A speaker connected. */
    public synchronized void connected() {
        everConnected = true;
        misses = 0;
        unreachableUntil = null;
    }

    private void leave(Entry entry, Phase phase, Duration time) {
        entry.phase = phase;
        entry.notBefore = Deadline.after(ticker, time);
    }

    private static boolean waiting(Entry entry) {
        return entry.notBefore != null && !entry.notBefore.hasPassed();
    }

    private boolean unreachable() {
        return unreachableUntil != null && !unreachableUntil.hasPassed();
    }

    @Override
    public synchronized String toString() {
        return "RelayDirectory[stations=" + entries.size() + "]";
    }
}
