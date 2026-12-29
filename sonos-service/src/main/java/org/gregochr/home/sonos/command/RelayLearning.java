package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.NoteKey;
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

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RelayReloads reloads;
    private final CommandCounts counts;
    private final RoomStates states;
    private final SonosTransport transport;
    private final Executor judges;
    private final LongSupplier ticker;
    /** The stations being read now, for any coordinator: one read of a station at a time. */
    final Set<NoteKey> reading = ConcurrentHashMap.newKeySet();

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

    /** What a station is learned from: a favourite's id and URI, or a station's number and address. */
    record Source(String id, String uri) {

        @Override
        public String toString() {
            return "Source[redacted]";
        }
    }

    /** Looks at a coordinator, and has its station's address read if it plays a favourite that should be learned. */
    void watch(PlayerId coordinator) {
        RelayRoom room = plays.rooms().of(coordinator);
        String media = room.media;
        if (room.transport != TransportState.PLAYING || media == null || RelayUris.favouriteId(media).isPresent()) {
            return;
        }
        source(room, media).ifPresent(found -> {
            NoteKey station = directory.noteKey(found.id(), found.uri());
            if (room.readAfter.get(station).map(Deadline::hasPassed).orElse(true)
                    && reading.add(station)) {
                // Asked after the mark is made: a read that ends in between has by then said what it learned.
                if (!directory.wantsLearning(found.id(), found.uri()) || !room.startWork()) {
                    reading.remove(station);
                    return;
                }
                room.readAfter.keep(station, Deadline.after(ticker, READ_AGAIN));
                aside(room, () -> learn(coordinator, room, found, station), () -> reading.remove(station));
            }
        });
    }

    /** Runs what waits on a speaker or a station off the tick's thread, one at a time for a coordinator. */
    private void aside(RelayRoom room, Runnable work, Runnable refused) {
        try {
            judges.execute(() -> {
                try {
                    work.run();
                } finally {
                    room.endWork();
                }
            });
        } catch (RejectedExecutionException shuttingDown) {
            room.endWork();
            refused.run();
        }
    }

    /**
     * What is loaded: the station this service started by its number, if it is that, which no favourite need list;
     * else the favourite this service started, if it is that, else any favourite of that URI; else the Global Player
     * station the address names, by its number. So a station no favourite lists is learned again after a restart, or
     * on a player that took it over, though only a room with an intent is moved.
     */
    private Optional<Source> source(RelayRoom room, String mediaUri) {
        RelayRoom.Intent intent = room.intent;
        if (intent != null && GlobalPlayer.isNumber(intent.favouriteId())
                && RelayUris.sameMedia(intent.uri(), mediaUri)) {
            return Optional.of(new Source(intent.favouriteId(), intent.uri()));
        }
        return states.catalogue().favourites().stream()
            .filter(entry -> RelayUris.isRadio(entry.uri()) && RelayUris.sameMedia(entry.uri(), mediaUri))
            .sorted((first, second) -> Boolean.compare(started(intent, second), started(intent, first)))
            .findFirst().map(entry -> new Source(entry.id(), entry.uri()))
            .or(() -> GlobalPlayer.read(mediaUri)
                .map(station -> new Source(station.id(), GlobalPlayer.uri(station.id()))));
    }

    private static boolean started(RelayRoom.Intent intent, Catalogue.FavouriteEntry entry) {
        return intent != null && intent.favouriteId().equals(entry.id());
    }

    private void learn(PlayerId coordinator, RelayRoom room, Source favourite, NoteKey note) {
        Optional<RelayStation> read;
        try {
            read = read(coordinator, room, favourite);
        } finally {
            // Held for the read alone: once learned, the station is being judged and is not read again.
            reading.remove(note);
        }
        read.ifPresent(station -> judge(favourite, station));
    }

    /** Reads the address of the station the coordinator plays; a failure is remembered against its room alone. */
    private Optional<RelayStation> read(PlayerId coordinator, RelayRoom room, Source favourite) {
        CallResult<Playing> read = transport.playing(coordinator, () -> Deadline.after(ticker, READ_LIMIT));
        if (!(read instanceof CallResult.Ok<Playing> ok) || ok.value().transport() != TransportState.PLAYING
                || !RelayUris.sameMedia(favourite.uri(), ok.value().mediaUri())) {
            return Optional.empty();
        }
        Optional<StationAddress> address = TrackAddress.of(ok.value().trackUri());
        if (address.isEmpty()) {
            room.readAfter.keep(directory.noteKey(favourite.id(), favourite.uri()),
                Deadline.after(ticker, NO_ADDRESS_AGAIN));
            return Optional.empty();
        }
        return Optional.of(directory.learn(favourite.id(), favourite.uri(), address.get()));
    }

    private void judge(Source favourite, RelayStation station) {
        Verdict verdict = station.awaitVerdict(Deadline.after(ticker, VERDICT_WAIT));
        var identity = directory.identity(favourite.id(), favourite.uri());
        directory.judged(identity, station, verdict);
        if (verdict == Verdict.SUITABLE) {
            // Learned again: a room that came off it may be moved once more.
            plays.rooms().all().values().forEach(other -> other.learnedAgain(identity));
        }
    }

    /** Decides, from what is true now, which rooms are to be moved, and makes the moves that can be made. */
    void movePending() {
        plays.rooms().all().forEach((coordinator, room) -> {
            decide(coordinator, room);
            move(coordinator, room);
        });
    }

    /**
     * A coordinator playing directly what this service played there, whose station can be offered now, is to be moved,
     * however and whenever the station became known; not to the station it last came off or could not reach.
     */
    private void decide(PlayerId coordinator, RelayRoom room) {
        RelayRoom.Intent intent = room.intent;
        if (intent == null || !free(room) || !direct(room, intent) || !coordinates(coordinator)
                || !settled(coordinator)) {
            return;
        }
        directory.offer(intent.favouriteId())
            .filter(known -> known.station() != room.left
                && RelayUris.sameMedia(known.favouriteUri(), room.media))
            .ifPresent(known -> room.pending =
                    new RelayRoom.Pending(intent.station(), counts.unchanged(coordinator)));
    }

    /** Whether nothing is waiting or under way for the room. Whether it may be moved at all is asked with the move. */
    private static boolean free(RelayRoom room) {
        return room.pending == null && !room.busy() && !room.working() && !room.leftOver;
    }

    /** Whether the room plays directly what this service played there. */
    private static boolean direct(RelayRoom room, RelayRoom.Intent intent) {
        return !intent.relayed() && room.transport == TransportState.PLAYING
            && RelayUris.sameMedia(intent.uri(), room.media);
    }

    private boolean coordinates(PlayerId player) {
        return transport.topology().flatMap(topology -> topology.groupOf(player))
            .filter(group -> player.equals(group.coordinator())).isPresent();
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
        if (now != TransportState.PLAYING || !reloads.ready(coordinator) || !settled(coordinator)
                || reloads.rampCovers(members(coordinator)) || !room.startWork()) {
            return;
        }
        room.pending = null;
        aside(room, () -> directory.offer(favourite.get().id(), room::offer)
            // Asked again here: a move that ran since this one was noted may have come off this very station.
            .filter(known -> known.station() != room.left)
            .ifPresent(known -> send(coordinator, move, favourite.get(), known)), () -> { });
    }

    /** Whether the coordinator's group has been left alone long enough for a move. */
    private boolean settled(PlayerId coordinator) {
        return counts.settled(members(coordinator), reloads::unfinished);
    }

    /** Whether the room still plays, directly and by our command, what was to be moved. */
    private static boolean stillWanted(RelayRoom room, RelayRoom.Pending move, ReloadSpec.Target favourite) {
        RelayRoom.Intent intent = room.intent;
        boolean ours = intent != null && move.station().equals(intent.station());
        boolean playing = room.transport == TransportState.PLAYING || room.transport == TransportState.TRANSITIONING;
        return ours && playing && !room.capped() && room.mayMove() && RelayUris.sameMedia(favourite.uri(), room.media)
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
        reloads.send(coordinator, favourite,
            ReloadSpec.Move.toRelay(known.relayUri(), PLAYING), move.unchanged(), result -> {
                if (result == ReloadSpec.Result.SENT) {
                    plays.movedToRelay(coordinator, favourite.key(), known.station());
                    plays.check(coordinator, favourite.key(), known.station(), since);
                } else if (result == ReloadSpec.Result.FELL_BACK || result == ReloadSpec.Result.OWED) {
                    // The speaker would not take it: not tried again with this station.
                    plays.rooms().of(coordinator).leftOff(known.station());
                }
            });
    }

    private Set<PlayerId> members(PlayerId coordinator) {
        return transport.topology().flatMap(topology -> topology.groupOf(coordinator))
            .map(group -> Set.copyOf(group.members())).orElse(Set.of(coordinator));
    }
}
