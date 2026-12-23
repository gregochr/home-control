package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Learning a station from a favourite that is playing directly, and moving the room to the relay once the station is
 * judged suitable (docs/STEP-11.md 3.2). Only a favourite this service started is moved.
 */
final class RelayLearning {

    /** How long a station may take to be judged: it needs about 11 s of one connection, and may be cut meanwhile. */
    static final Duration VERDICT_WAIT = Duration.ofSeconds(30);
    /** The limit of each call of the direct read. */
    static final Duration READ_LIMIT = Duration.ofSeconds(2);
    /** How long after a read that failed or did not match before a favourite is read again. */
    static final Duration READ_AGAIN = Duration.ofSeconds(30);
    /** How long after a track that wraps no web address before a favourite is read again. */
    static final Duration NO_ADDRESS_AGAIN = Duration.ofMinutes(5);

    private static final Set<TransportState> PLAYING = Set.of(TransportState.PLAYING);

    /** A move to the relay that is waiting to be made, with the stamp taken when its station was read. */
    private record Pending(String favouriteId, BooleanSupplier unchanged) {
    }

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final CommandCounts counts;
    private final RoomStates states;
    private final SonosTransport transport;
    private final RelayObserver observer;
    private final Executor judges;
    private final LongSupplier ticker;
    private final Map<String, Deadline> later = new ConcurrentHashMap<>();
    private final Map<PlayerId, Pending> pending = new ConcurrentHashMap<>();

    RelayLearning(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, CommandCounts counts,
                  RoomStates states, SonosTransport transport, RelayObserver observer, Executor judges,
                  LongSupplier ticker) {
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.counts = counts;
        this.states = states;
        this.transport = transport;
        this.observer = observer;
        this.judges = judges;
        this.ticker = ticker;
    }

    /** Looks at a coordinator, and reads its station's address if it plays a favourite that should be learned. */
    void watch(PlayerId coordinator) {
        String media = observer.mediaOf(coordinator);
        if (observer.transportOf(coordinator) != TransportState.PLAYING || media == null
                || RelayUris.favouriteId(media).isPresent()) {
            return;
        }
        favourite(coordinator, media).ifPresent(found -> {
            Deadline wait = later.get(found.id());
            if ((wait == null || wait.hasPassed()) && directory.wantsLearning(found.id(), found.uri())) {
                learn(coordinator, found);
            }
        });
    }

    /** The favourite loaded: the one this service started, if it is that, else any favourite of that URI. */
    private Optional<Catalogue.FavouriteEntry> favourite(PlayerId coordinator, String mediaUri) {
        Optional<RelayPlays.Intent> intent = plays.intent(coordinator);
        return states.catalogue().favourites().stream()
            .filter(entry -> RelayUris.isRadio(entry.uri()) && RelayUris.sameMedia(entry.uri(), mediaUri))
            .sorted((first, second) -> Boolean.compare(started(intent, second), started(intent, first)))
            .findFirst();
    }

    private static boolean started(Optional<RelayPlays.Intent> intent, Catalogue.FavouriteEntry entry) {
        return intent.filter(found -> found.favouriteId().equals(entry.id())).isPresent();
    }

    private void learn(PlayerId coordinator, Catalogue.FavouriteEntry favourite) {
        BooleanSupplier unchanged = counts.unchanged(coordinator);
        later.put(favourite.id(), Deadline.after(ticker, READ_AGAIN));
        CallResult<Playing> read = transport.playing(coordinator, () -> Deadline.after(ticker, READ_LIMIT));
        if (!(read instanceof CallResult.Ok<Playing> ok) || ok.value().transport() != TransportState.PLAYING
                || !RelayUris.sameMedia(favourite.uri(), ok.value().mediaUri())) {
            return;
        }
        Optional<StationAddress> address = TrackAddress.of(ok.value().trackUri());
        if (address.isEmpty()) {
            later.put(favourite.id(), Deadline.after(ticker, NO_ADDRESS_AGAIN));
            return;
        }
        RelayStation station = directory.learn(favourite.id(), favourite.uri(), address.get());
        judges.execute(() -> {
            Verdict verdict = station.awaitVerdict(Deadline.after(ticker, VERDICT_WAIT));
            directory.judged(favourite.id(), station, verdict);
            if (verdict == Verdict.SUITABLE) {
                pending.put(coordinator, new Pending(favourite.id(), unchanged));
            }
        });
    }

    /** Makes the moves that are waiting and can be made now. */
    void movePending() {
        pending.forEach(this::move);
    }

    private void move(PlayerId coordinator, Pending move) {
        Optional<ReloadSpec.Target> favourite = reloads.target(move.favouriteId());
        TransportState now = observer.transportOf(coordinator);
        String media = observer.mediaOf(coordinator);
        boolean ours = plays.intent(coordinator)
            .filter(intent -> intent.favouriteId().equals(move.favouriteId())).isPresent();
        boolean playing = now == TransportState.PLAYING || now == TransportState.TRANSITIONING;
        if (!ours || favourite.isEmpty() || !playing || plays.direct(coordinator)
                || !RelayUris.sameMedia(favourite.get().uri(), media) || !move.unchanged().getAsBoolean()) {
            pending.remove(coordinator, move);
            return;
        }
        if (reloads.busy(coordinator) || now != TransportState.PLAYING
                || reloads.rampCovers(members(coordinator))) {
            return;
        }
        pending.remove(coordinator, move);
        directory.offer(move.favouriteId()).ifPresent(known -> send(coordinator, move, favourite.get(), known));
    }

    private void send(PlayerId coordinator, Pending move, ReloadSpec.Target favourite, RelayDirectory.Known known) {
        long since = ticker.getAsLong();
        if (plays.closed()) {
            return;
        }
        if (!known.station().awaitAudio(Deadline.after(ticker, RelayPlays.AUDIO_WAIT))) {
            directory.forget(favourite.id());
            return;
        }
        reloads.send(coordinator, favourite, new RelayReloads.Move(known.relayUri(), PLAYING, PLAYING),
            move.unchanged(), result -> {
                if (result == ReloadSpec.Result.SENT) {
                    plays.movedToRelay(coordinator);
                    plays.check(coordinator, favourite.id(), known.station(), since, move.unchanged());
                } else if (result == ReloadSpec.Result.RAMP) {
                    pending.putIfAbsent(coordinator, move);
                }
            });
    }

    private Set<PlayerId> members(PlayerId coordinator) {
        return transport.topology().flatMap(topology -> topology.groupOf(coordinator))
            .map(group -> Set.copyOf(group.members())).orElse(Set.of(coordinator));
    }
}
