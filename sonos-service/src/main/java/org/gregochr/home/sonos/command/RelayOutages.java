package org.gregochr.home.sonos.command;

import java.net.InetAddress;
import java.util.List;
import java.util.Optional;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.relay.EndReason;
import org.gregochr.home.sonos.relay.Ending;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;

/**
 * The speaker that is lost to us while it plays one of our stations (docs/STEP-11.md 3.5): it is reported offline, the
 * relay drops its listener for taking nothing, or no listener of the room's is there for 30 s. It is then owed its
 * music, and what it says when it speaks again is no change made in front of us.
 */
final class RelayOutages {

    /** How long a room on the relay may be without a listener: more than a speaker's buffer. */
    private static final long DEAF_NANOS = Ticker.nanos(java.time.Duration.ofSeconds(30));

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final CommandCounts counts;
    private final SonosTransport transport;
    private final LongSupplier ticker;

    RelayOutages(RelayDirectory directory, RelayPlays plays, CommandCounts counts, SonosTransport transport,
                 LongSupplier ticker) {
        this.directory = directory;
        this.plays = plays;
        this.counts = counts;
        this.transport = transport;
        this.ticker = ticker;
    }

    /** The coordinator is reported offline, or has gone from the groups. */
    void unreachable(PlayerId coordinator) {
        RelayRoom room = plays.rooms().of(coordinator);
        ours(coordinator, room).ifPresent(key ->
            plays.debts().lost(coordinator, key, room.media, plays.mark(), true));
    }

    /**
     * Looks for a listener of the room's dropped for taking nothing, with none left. Asked before a report is read,
     * since the stop it brings may be the first word.
     */
    void stuck(PlayerId coordinator) {
        RelayRoom room = plays.rooms().of(coordinator);
        Optional<RelayKey> key = relayed(coordinator, room);
        if (key.isEmpty()) {
            return;
        }
        Optional<Ending> last = lastEnding(coordinator, room, key.get())
            .filter(ending -> ending.reason() == EndReason.WRITE_STUCK && ending.tick() != room.stuckAt
                && ending.tick() - room.speaker.loaded().at() >= 0);
        if (last.isEmpty() || listened(coordinator, room, key.get())) {
            return;
        }
        room.stuckAt = last.get().tick();
        plays.debts().lost(coordinator, key.get(), room.media, plays.mark(), true);
        room.speaker.unknown();
    }

    /** A tick's look: a room that says it plays our relay's address with nobody of its own on the line. */
    void watch(PlayerId coordinator) {
        stuck(coordinator);
        RelayRoom room = plays.rooms().of(coordinator);
        Optional<RelayKey> key = relayed(coordinator, room).filter(found -> room.owed == null && room.check == null
            && !room.leftOver && !room.busy() && room.transport == TransportState.PLAYING
            // What one out of reach was last heard to do says nothing of now.
            && transport.status(coordinator).online() && !listened(coordinator, room, found));
        if (key.isEmpty()) {
            room.deafSince = null;
        } else if (room.deafSince == null) {
            room.deafSince = ticker.getAsLong();
        } else if (ticker.getAsLong() - room.deafSince >= DEAF_NANOS) {
            Mark lost = new Mark(plays.mark().seq(), room.deafSince);
            room.deafSince = null;
            plays.debts().lost(coordinator, key.get(), room.media, lost, false);
        }
    }

    /** A state is about to be noted: one that follows a spell is no change made in front of us. */
    void before(PlayerId coordinator, TransportState state) {
        RelayRoom room = plays.rooms().of(coordinator);
        plays.debts().spoke(coordinator);
        RelayRoom.Owed owed = room.owed;
        // Until it is seen playing again, a stop is of the spell.
        if (state == TransportState.STOPPED && owed != null && owed.spell() != null && !owed.spell().unheard()
                && room.speaker.playedSince(owed.cause().since()).isEmpty()) {
            room.speaker.unknown();
        }
    }

    /** A direct read found the coordinator so. */
    void read(PlayerId coordinator, TransportState state, String uri, Mark at) {
        RelayRoom room = plays.rooms().of(coordinator);
        RelayRoom.Owed owed = room.owed;
        if (owed == null || owed.spell() == null || uri == null) {
            return;
        }
        String address = owed.spell().address();
        if (address != null && !RelayUris.sameMedia(address, uri)) {
            // Someone chose another source: nothing is owed, and the report that was lost is made up.
            room.swapOwed(owed, null);
            room.media = uri;
            room.transport = state;
            plays.observed(coordinator, uri);
        } else if (owed.spell().unheard()
                && (state == TransportState.STOPPED || state == TransportState.PAUSED)
                && lastEnding(coordinator, room, owed.key())
                    .filter(ending -> ending.reason() == EndReason.CLIENT_CLOSED).isPresent()) {
            // Never out of reach and it hung up itself: a person's stop, whose report was lost.
            counts.appStopped(coordinator, at);
        }
    }

    /** The key of the relay address the coordinator plays or is opening, unless silence is wanted of it. */
    private Optional<RelayKey> relayed(PlayerId coordinator, RelayRoom room) {
        return ours(coordinator, room).filter(key -> RelayUris.key(room.media).isPresent());
    }

    /** The key of our station the coordinator plays or is opening, on either address, with music still wanted. */
    private Optional<RelayKey> ours(PlayerId coordinator, RelayRoom room) {
        TransportState now = room.transport;
        if (now != TransportState.PLAYING && now != TransportState.TRANSITIONING || counts.silent(coordinator)
                || !counts.leads(coordinator)) {
            return Optional.empty();
        }
        RelayRoom.Intent intent = room.intent;
        return RelayUris.key(room.media).or(() -> Optional.ofNullable(intent)
            .filter(found -> RelayUris.isRadio(found.uri()) && RelayUris.sameMedia(found.uri(), room.media))
            .map(found -> RelayKey.of(found.favouriteId(), found.uri())));
    }

    private boolean listened(PlayerId coordinator, RelayRoom room, RelayKey key) {
        Predicate<InetAddress> speakers = RoomSpeakers.of(transport, coordinator)::mayBe;
        return station(room, key).map(RelayStation::listeningFrom).orElse(java.util.Set.of()).stream()
            .anyMatch(speakers);
    }

    private Optional<Ending> lastEnding(PlayerId coordinator, RelayRoom room, RelayKey key) {
        Predicate<InetAddress> speakers = RoomSpeakers.of(transport, coordinator)::mayBe;
        List<Ending> endings = station(room, key).map(RelayStation::endings).orElse(List.of());
        return endings.stream().filter(ending -> speakers.test(ending.from()))
            .reduce((earlier, later) -> later);
    }

    private Optional<RelayStation> station(RelayRoom room, RelayKey key) {
        return room.stationGivenFor(key).or(() -> directory.served(key));
    }
}
