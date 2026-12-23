package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;

/** Queues reloads, and remembers which coordinator has one on its way. */
final class RelayReloads {

    /** How long a queued reload is waited for before another may be queued, should it never report. */
    static final Duration IN_FLIGHT = Duration.ofSeconds(30);
    /** How long a room is left alone after a reload of it failed. */
    static final Duration AFTER_A_FAILURE = Duration.ofSeconds(5);

    private final ReloadQueue queue;
    private final RoomStates states;
    private final RelayPlays plays;
    private final ReloadWindows windows;
    private final LongSupplier ticker;
    private final Map<PlayerId, Deadline> inFlight = new ConcurrentHashMap<>();

    RelayReloads(ReloadQueue queue, RoomStates states, RelayPlays plays, ReloadWindows windows,
                 LongSupplier ticker) {
        this.queue = queue;
        this.states = states;
        this.plays = plays;
        this.windows = windows;
        this.ticker = ticker;
    }

    /** A favourite by its hashed id, if the catalogue lists it with a URI. */
    Optional<ReloadSpec.Target> target(String favouriteId) {
        return states.catalogue().favourites().stream()
            .filter(favourite -> favourite.id().equals(favouriteId) && favourite.uri() != null)
            .map(favourite -> new ReloadSpec.Target(favouriteId, favourite.key().value(), favourite.uri()))
            .findFirst();
    }

    boolean favouritesListed() {
        return !states.catalogue().favourites().isEmpty();
    }

    boolean rampCovers(Collection<PlayerId> players) {
        return queue.rampCovers(states.catalogue(), players);
    }

    void await(CommandId id, Duration patience) throws InterruptedException {
        queue.await(id, patience);
    }

    boolean busy(PlayerId coordinator) {
        Deadline until = inFlight.get(coordinator);
        return until != null && !until.hasPassed();
    }

    /** Where a reload goes and in which states it may act. */
    record Move(String relayUri, Set<TransportState> from, Set<TransportState> playIn) {

        static Move toStation(Set<TransportState> from, Set<TransportState> playIn) {
            return new Move(null, from, playIn);
        }
    }

    /**
     * Queues a reload on the coordinator's queue.
     *
     * @return the command's id, or empty if the coordinator has no room or the queue refused it
     */
    Optional<CommandId> send(PlayerId coordinator, ReloadSpec.Target favourite, Move move, BooleanSupplier unchanged,
                             Consumer<ReloadSpec.Result> done) {
        Optional<Catalogue.RoomEntry> room = states.catalogue().roomOf(coordinator);
        if (room.isEmpty()) {
            return Optional.empty();
        }
        inFlight.put(coordinator, Deadline.after(ticker, IN_FLIGHT));
        ReloadSpec spec = new ReloadSpec(coordinator, favourite, move.relayUri(), move.from(), move.playIn(),
            unchanged, windows, result -> {
                if (result == ReloadSpec.Result.FAILED) {
                    inFlight.put(coordinator, Deadline.after(ticker, AFTER_A_FAILURE));
                } else {
                    inFlight.remove(coordinator);
                }
                if (result == ReloadSpec.Result.SENT) {
                    plays.reloaded(coordinator);
                }
                done.accept(result);
            });
        Optional<CommandId> queued = queue.enqueue(room.get().resource(), spec);
        if (queued.isEmpty()) {
            inFlight.remove(coordinator);
        }
        return queued;
    }
}
