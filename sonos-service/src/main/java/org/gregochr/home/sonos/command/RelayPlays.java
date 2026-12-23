package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * What plays and the relay supervisor share: which favourite this service started on each coordinator (only those are
 * ever moved to the relay), the checks that a speaker connected, and the limit of reloads per room
 * (docs/STEP-11.md 3.1 to 3.5).
 */
public final class RelayPlays implements RelayHook {

    /** The longest a play waits for its station to deliver audio. */
    static final Duration AUDIO_WAIT = Duration.ofSeconds(2);
    /** How long after a play or reload the speaker must have connected. */
    static final Duration CONNECT_WITHIN = Duration.ofSeconds(5);
    /** At most this many reloads per room in {@link #WINDOW}; then the room is left direct for {@link #DIRECT_FOR}. */
    static final int RELOADS_MOST = 3;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration DIRECT_FOR = Duration.ofHours(1);

    /**
     * What this service started on a coordinator. {@code seen} once the speaker has reported it, so that a late report
     * of what played before does not end it.
     */
    record Intent(String favouriteId, String uri, boolean relayed, boolean seen) {

        @Override
        public String toString() {
            return "Intent[redacted]";
        }
    }

    /** A check, at {@code due}, that the coordinator connected to the station since {@code since}. */
    record Check(PlayerId coordinator, String favouriteId, RelayStation station, long since, Deadline due,
                 BooleanSupplier unchanged) {
    }

    private final RelayDirectory directory;
    private final CommandCounts counts;
    private final LongSupplier ticker;
    private final Map<PlayerId, Intent> intents = new ConcurrentHashMap<>();
    private final Map<PlayerId, Deque<Deadline>> reloads = new ConcurrentHashMap<>();
    private final Map<PlayerId, Deadline> direct = new ConcurrentHashMap<>();
    private final ConcurrentLinkedQueue<Check> checks = new ConcurrentLinkedQueue<>();
    private volatile boolean closed;

    /**
     * Creates the notes.
     *
     * @param directory the stations
     * @param counts the accepted commands, for the stamp a fallback is guarded by
     * @param ticker the monotonic source
     */
    public RelayPlays(RelayDirectory directory, CommandCounts counts, LongSupplier ticker) {
        this.directory = directory;
        this.counts = counts;
        this.ticker = ticker;
    }

    @Override
    public Optional<Offer> offer(String favouriteId, PlayerId coordinator) {
        if (closed || direct(coordinator)) {
            return Optional.empty();
        }
        Optional<RelayDirectory.Known> known = directory.offer(favouriteId);
        if (known.isEmpty()) {
            return Optional.empty();
        }
        long since = ticker.getAsLong();
        if (!known.get().station().awaitAudio(Deadline.after(ticker, AUDIO_WAIT))) {
            // The address may be out of date: the next direct play learns it again.
            directory.forget(favouriteId);
            return Optional.empty();
        }
        return Optional.of(new Offer(new RelaySource(known.get().favouriteUri(), known.get().relayUri()),
            known.get().station(), since));
    }

    @Override
    public void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result, Offer offer) {
        if (!(spec instanceof FavouriteSpec favourite)) {
            intents.remove(coordinator);
            return;
        }
        intents.put(coordinator, new Intent(favourite.favouriteId(), result.uri(), result.relayed(), false));
        if (result.relayed()) {
            check(coordinator, favourite.favouriteId(), offer.station(), offer.since(),
                counts.unchangedSincePlay(coordinator));
        }
    }

    /** Notes a check that the coordinator connects to the station it was just given. */
    void check(PlayerId coordinator, String favouriteId, RelayStation station, long since,
               BooleanSupplier unchanged) {
        checks.add(new Check(coordinator, favouriteId, station, since, Deadline.after(ticker, CONNECT_WITHIN),
            unchanged));
    }

    /** A reload gave the coordinator a relay address. */
    void movedToRelay(PlayerId coordinator) {
        intents.computeIfPresent(coordinator, (key, intent) ->
            new Intent(intent.favouriteId(), intent.uri(), true, intent.seen()));
    }

    /** Takes the checks that are due. */
    List<Check> dueChecks() {
        List<Check> due = new ArrayList<>();
        checks.removeIf(check -> {
            boolean passed = check.due().hasPassed();
            if (passed) {
                due.add(check);
            }
            return passed;
        });
        return due;
    }

    /** What this service started on a coordinator and still finds there. */
    Optional<Intent> intent(PlayerId coordinator) {
        return Optional.ofNullable(intents.get(coordinator));
    }

    /** The coordinators this service gave a relay address. */
    List<PlayerId> relayed() {
        return intents.entrySet().stream().filter(entry -> entry.getValue().relayed()).map(Map.Entry::getKey).toList();
    }

    /**
     * A speaker reported what it is loaded with: once it has shown what was started, anything else ends the note.
     */
    void observed(PlayerId player, String uri) {
        intents.computeIfPresent(player, (key, intent) -> {
            boolean same = RelayUris.sameMedia(intent.uri(), uri)
                || RelayUris.favouriteId(uri).filter(intent.favouriteId()::equals).isPresent();
            if (same) {
                return new Intent(intent.favouriteId(), intent.uri(), intent.relayed(), true);
            }
            return intent.seen() ? null : intent;
        });
    }

    /** A reload was sent to a room; the third within the window leaves the room direct for an hour. */
    void reloaded(PlayerId coordinator) {
        Deque<Deadline> sent = reloads.computeIfAbsent(coordinator, key -> new ArrayDeque<>());
        synchronized (sent) {
            sent.removeIf(Deadline::hasPassed);
            sent.add(Deadline.after(ticker, WINDOW));
            if (sent.size() >= RELOADS_MOST) {
                sent.clear();
                direct.put(coordinator, Deadline.after(ticker, DIRECT_FOR));
            }
        }
    }

    /** Whether the room is left to play directly, after too many reloads. */
    boolean direct(PlayerId coordinator) {
        Deadline until = direct.get(coordinator);
        return until != null && !until.hasPassed();
    }

    /** Whether shutdown has begun. */
    boolean closed() {
        return closed;
    }

    /** No play or learning goes to the relay from now on. */
    void close() {
        closed = true;
    }
}
