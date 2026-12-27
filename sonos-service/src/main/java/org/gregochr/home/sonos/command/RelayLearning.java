package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandId;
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
import org.gregochr.home.sonos.room.KeptVersions;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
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

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final CommandCounts counts;
    private final RoomStates states;
    private final SonosTransport transport;
    private final Executor judges;
    private final LongSupplier ticker;
    /** When each station may be read again (each version of a favourite whose station has no identity of its own). */
    private final KeptVersions<Deadline> later = new KeptVersions<>();

    RelayLearning(RelayDirectory directory, RelayPlays plays, RelayReloads reloads, CommandCounts counts,
                  RoomStates states, SonosTransport transport, Executor judges, LongSupplier ticker) {
        this.directory = directory;
        this.plays = plays;
        this.reloads = reloads;
        this.counts = counts;
        this.states = states;
        this.transport = transport;
        this.judges = judges;
        this.ticker = ticker;
    }

    /** Looks at a coordinator, and has its station's address read if it plays a favourite that should be learned. */
    void watch(PlayerId coordinator) {
        RelayRoom room = plays.rooms().of(coordinator);
        String media = room.media;
        if (room.transport != TransportState.PLAYING || media == null || RelayUris.favouriteId(media).isPresent()) {
            return;
        }
        favourite(room, media).ifPresent(found -> {
            RelayKey version = directory.noteKey(found.id(), found.uri());
            if (later.get(version).map(Deadline::hasPassed).orElse(true)
                    && directory.wantsLearning(found.id(), found.uri())
                    && room.startWork()) {
                later.keep(version, Deadline.after(ticker, READ_AGAIN));
                // Stamped now: a command accepted before the read runs counts too.
                BooleanSupplier unchanged = counts.unchanged(coordinator);
                aside(room, () -> learn(coordinator, found, unchanged));
            }
        });
    }

    /** Runs what waits on a speaker or a station off the tick's thread, one at a time for a coordinator. */
    private void aside(RelayRoom room, Runnable work) {
        judges.execute(() -> {
            try {
                work.run();
            } finally {
                room.endWork();
            }
        });
    }

    /** The favourite loaded: the one this service started, if it is that, else any favourite of that URI. */
    private Optional<Catalogue.FavouriteEntry> favourite(RelayRoom room, String mediaUri) {
        RelayRoom.Intent intent = room.intent;
        return states.catalogue().favourites().stream()
            .filter(entry -> RelayUris.isRadio(entry.uri()) && RelayUris.sameMedia(entry.uri(), mediaUri))
            .sorted((first, second) -> Boolean.compare(started(intent, second), started(intent, first)))
            .findFirst();
    }

    private static boolean started(RelayRoom.Intent intent, Catalogue.FavouriteEntry entry) {
        return intent != null && intent.favouriteId().equals(entry.id());
    }

    private void learn(PlayerId coordinator, Catalogue.FavouriteEntry favourite, BooleanSupplier unchanged) {
        CallResult<Playing> read = transport.playing(coordinator, () -> Deadline.after(ticker, READ_LIMIT));
        if (!(read instanceof CallResult.Ok<Playing> ok) || ok.value().transport() != TransportState.PLAYING
                || !RelayUris.sameMedia(favourite.uri(), ok.value().mediaUri())) {
            return;
        }
        Optional<StationAddress> address = TrackAddress.of(ok.value().trackUri());
        if (address.isEmpty()) {
            later.keep(directory.noteKey(favourite.id(), favourite.uri()),
                Deadline.after(ticker, NO_ADDRESS_AGAIN));
            return;
        }
        RelayStation station = directory.learn(favourite.id(), favourite.uri(), address.get());
        Verdict verdict = station.awaitVerdict(Deadline.after(ticker, VERDICT_WAIT));
        var identity = directory.identity(favourite.id(), favourite.uri());
        directory.judged(identity, station, verdict);
        if (verdict == Verdict.SUITABLE) {
            suitable(favourite, coordinator, unchanged);
        }
    }

    /** Every coordinator playing the station directly by a command of ours is to be moved. */
    private void suitable(Catalogue.FavouriteEntry learned, PlayerId reader, BooleanSupplier sinceRead) {
        var station = directory.identity(learned.id(), learned.uri());
        plays.rooms().all().forEach((coordinator, room) -> {
            RelayRoom.Intent intent = room.intent;
            if (intent != null && !intent.relayed() && station.equals(intent.station())) {
                room.pending = new RelayRoom.Pending(station,
                    coordinator.equals(reader) ? sinceRead : counts.unchanged(coordinator));
            }
        });
    }

    /** Makes the moves that are waiting and can be made now. */
    void movePending() {
        plays.rooms().all().forEach(this::move);
    }

    private void move(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Pending move = room.pending;
        if (move == null) {
            return;
        }
        // A room is moved with what it was given, whichever favourite's read learned the station.
        RelayRoom.Intent intent = room.intent;
        Optional<ReloadSpec.Target> favourite = intent == null
            ? Optional.empty() : reloads.target(intent.favouriteId());
        TransportState now = room.transport;
        if (favourite.isEmpty() || !stillWanted(room, move, favourite.get())) {
            room.pending = null;
            return;
        }
        if (now != TransportState.PLAYING || !reloads.ready(coordinator)
                || reloads.rampCovers(members(coordinator)) || !room.startWork()) {
            return;
        }
        room.pending = null;
        aside(room, () -> directory.offer(favourite.get().id())
            .ifPresent(known -> send(coordinator, move, favourite.get(), known)));
    }

    /** Whether the room still plays, directly and by our command, what was to be moved. */
    private static boolean stillWanted(RelayRoom room, RelayRoom.Pending move, ReloadSpec.Target favourite) {
        RelayRoom.Intent intent = room.intent;
        boolean ours = intent != null && move.station().equals(intent.station());
        boolean playing = room.transport == TransportState.PLAYING || room.transport == TransportState.TRANSITIONING;
        return ours && playing && room.mayMove() && RelayUris.sameMedia(favourite.uri(), room.media)
            && move.unchanged().getAsBoolean();
    }

    private void send(PlayerId coordinator, RelayRoom.Pending move, ReloadSpec.Target favourite,
                      RelayDirectory.Known known) {
        long since = ticker.getAsLong();
        // The station known may be of the favourite as it was before an edit: its address is of another version.
        if (plays.closed() || !known.favouriteUri().equals(favourite.uri())) {
            return;
        }
        if (!known.station().awaitAudio(Deadline.after(ticker, RelayPlays.AUDIO_WAIT))) {
            plays.noAudioInTime(favourite.id(), known);
            return;
        }
        RelayRoom room = plays.rooms().of(coordinator);
        Optional<CommandId> queued = reloads.send(coordinator, favourite,
            ReloadSpec.Move.toRelay(known.relayUri(), PLAYING), move.unchanged(), result -> {
                if (result == ReloadSpec.Result.SENT) {
                    plays.movedToRelay(coordinator, favourite.key(), known.station());
                    plays.check(coordinator, favourite.key(), known.station(), since, move.unchanged());
                } else if (result == ReloadSpec.Result.SKIPPED || result == ReloadSpec.Result.FAILED
                        || result == ReloadSpec.Result.RAMP) {
                    // Nothing was loaded: tried again, after the back-off the reload's note sets.
                    room.pending = move;
                }
            });
        if (queued.isEmpty()) {
            room.pending = move;
        }
    }

    private Set<PlayerId> members(PlayerId coordinator) {
        return transport.topology().flatMap(topology -> topology.groupOf(coordinator))
            .map(group -> Set.copyOf(group.members())).orElse(Set.of(coordinator));
    }
}
