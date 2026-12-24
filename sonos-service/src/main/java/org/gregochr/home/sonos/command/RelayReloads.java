package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RoomStates;

/** Queues reloads, and notes on the coordinator's record what became of each. */
final class RelayReloads {

    private final ReloadQueue queue;
    private final RoomStates states;
    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final ReloadWindows windows;

    RelayReloads(ReloadQueue queue, RoomStates states, RelayDirectory directory, RelayPlays plays,
                 ReloadWindows windows) {
        this.queue = queue;
        this.states = states;
        this.directory = directory;
        this.plays = plays;
        this.windows = windows;
    }

    /** A favourite to move to the relay: as the catalogue lists it now, if it does with a URI. */
    Optional<ReloadSpec.Target> target(String favouriteId) {
        return states.catalogue().favourites().stream()
            .filter(favourite -> favourite.id().equals(favouriteId) && favourite.uri() != null)
            .map(favourite -> new ReloadSpec.Target(favouriteId, favourite.key().value(), favourite.uri(), null))
            .findFirst();
    }

    /**
     * What a room holding a relay address is given back: the copy of that version kept when the relay took it, else the
     * catalogue's favourite (an earlier run's address), else only the key, for which the room is cleared.
     */
    ReloadSpec.Target stationTarget(RelayKey key) {
        return directory.copyHeld(key)
            .map(held -> new ReloadSpec.Target(key, held.alias(), held.favourite().uri(), held.favourite()))
            .or(() -> target(key.favouriteId())
                .map(listed -> new ReloadSpec.Target(key, listed.alias(), listed.uri(), null)))
            .orElseGet(() -> new ReloadSpec.Target(key, null, null, null));
    }

    Optional<Catalogue.RoomEntry> roomOf(PlayerId player) {
        return states.catalogue().roomOf(player);
    }

    boolean favouritesListed() {
        return states.favouritesKnown();
    }

    boolean rampCovers(Collection<PlayerId> players) {
        return queue.rampCovers(states.catalogue(), players);
    }

    /** Whether nothing is on its way to the coordinator and no failure is still being left alone. */
    boolean ready(PlayerId coordinator) {
        RelayRoom room = plays.rooms().of(coordinator);
        return !room.busy() && !room.backingOff();
    }

    /**
     * Queues a reload on the coordinator's queue.
     *
     * @return the command's id, or empty if the coordinator has no room or the queue refused it
     */
    Optional<CommandId> send(PlayerId coordinator, ReloadSpec.Target favourite, ReloadSpec.Move move,
                             BooleanSupplier unchanged, Consumer<ReloadSpec.Result> done) {
        Optional<Catalogue.RoomEntry> entry = states.catalogue().roomOf(coordinator);
        RelayRoom room = plays.rooms().of(coordinator);
        if (entry.isEmpty()) {
            room.failed(unchanged);
            return Optional.empty();
        }
        room.claim();
        ReloadSpec.Done noted = new ReloadSpec.Done() {
            @Override
            public void started() {
                room.runStarted();
            }

            @Override
            public void accept(ReloadSpec.Result result) {
                note(room, favourite, move, unchanged, result);
                done.accept(result);
            }
        };
        ReloadSpec spec = new ReloadSpec(coordinator, favourite, move, unchanged, windows, plays, noted);
        Optional<CommandId> queued = queue.enqueue(entry.get().resource(), spec);
        if (queued.isEmpty()) {
            room.release();
            room.failed(unchanged);
        }
        return queued;
    }

    private static void note(RelayRoom room, ReloadSpec.Target favourite, ReloadSpec.Move move,
                             BooleanSupplier unchanged, ReloadSpec.Result result) {
        room.release();
        // A restart after a speaker rejoined has its own debt: nothing here owes the room or holds it back.
        if (move.rejoin() != null && result != ReloadSpec.Result.SENT) {
            if (result == ReloadSpec.Result.FELL_BACK) {
                room.reloaded();
            }
            return;
        }
        switch (result) {
            case SENT -> {
                // What was just set, until the speaker's event says so: the next tick must not act on the old address.
                room.media = address(favourite, move);
                room.settled();
                room.paid();
                if (!move.relayed()) {
                    // It can be moved again, once the station is learned again.
                    room.onRelay(false);
                }
                if (!move.resume()) {
                    room.reloaded();
                }
            }
            case SKIPPED, FAILED, FELL_BACK, MOVED_ON -> room.failed(unchanged);
            case OWED -> {
                room.failed(unchanged);
                room.owe(favourite.key(), unchanged);
            }
            case RAMP -> {
                // Tried again when the ramp has ended.
            }
        }
    }

    private static String address(ReloadSpec.Target favourite, ReloadSpec.Move move) {
        if (move.relayed()) {
            return move.relayUri();
        }
        return favourite.uri() == null ? "" : favourite.uri();
    }
}
