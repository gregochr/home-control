package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RoomStates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Queues reloads, and notes on the coordinator's record what became of each. */
final class RelayReloads {

    private static final Logger LOG = LoggerFactory.getLogger(RelayReloads.class);

    /** The results after which the speaker may have been made to stop. */
    private static final Set<ReloadSpec.Result> INTERRUPTING =
        Set.of(ReloadSpec.Result.SENT, ReloadSpec.Result.FELL_BACK, ReloadSpec.Result.OWED);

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

    /**
     * A favourite to move to the relay: as the catalogue lists it now, if it does with a URI. A station played by its
     * number needs no favourite: its number says all there is to say.
     */
    Optional<ReloadSpec.Target> target(String favouriteId) {
        if (GlobalPlayer.isNumber(favouriteId)) {
            Optional<Favourite> favourite = states.favouriteOfStation(favouriteId);
            Favourite station = GlobalPlayer.station(favouriteId,
                favourite.map(Favourite::title).orElse(""), favourite.map(Favourite::artUri).orElse(null));
            return Optional.of(new ReloadSpec.Target(favouriteId, null, station.uri(), station));
        }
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
                .map(listed -> new ReloadSpec.Target(key, listed.alias(), listed.uri(), listed.copy())))
            .orElseGet(() -> new ReloadSpec.Target(key, null, null, null));
    }

    boolean favouritesListed() {
        return states.favouritesKnown();
    }

    boolean unfinished(CommandId command) {
        return queue.unfinished(command);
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
     * Queues a recovery, which {@code may} decides about when it runs. None is queued while it must wait.
     *
     * @return the command's id, or empty if nothing was queued
     */
    Optional<CommandId> send(PlayerId coordinator, ReloadSpec.Target favourite, ReloadSpec.Move move, Recovery may,
                             Consumer<ReloadSpec.Result> done) {
        if (may.ask() == Recovery.Answer.WAIT) {
            return Optional.empty();
        }
        return send(coordinator, favourite, move, () -> true, may, plays.debts().unchanged(coordinator), done);
    }

    /** As {@link #send} for a recovery, at shutdown: queued even while it must wait, and asked again when it runs. */
    void sendLast(PlayerId coordinator, ReloadSpec.Target favourite, ReloadSpec.Move move, Recovery may,
                  Consumer<ReloadSpec.Result> done) {
        send(coordinator, favourite, move, () -> true, may, plays.debts().unchanged(coordinator), done);
    }

    /**
     * Queues a reload on the coordinator's queue.
     *
     * @return the command's id, or empty if the coordinator has no room or the queue refused it
     */
    Optional<CommandId> send(PlayerId coordinator, ReloadSpec.Target favourite, ReloadSpec.Move move,
                             BooleanSupplier unchanged, Consumer<ReloadSpec.Result> done) {
        return send(coordinator, favourite, move, unchanged, null, unchanged, done);
    }

    /** {@code guard} holds a move back, {@code may} a recovery; {@code unchanged} says when to stop waiting. */
    private Optional<CommandId> send(PlayerId coordinator, ReloadSpec.Target favourite, ReloadSpec.Move move,
                                     BooleanSupplier guard, Recovery may, BooleanSupplier unchanged,
                                     Consumer<ReloadSpec.Result> done) {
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
                // Let go only once all of it is noted: a tick in between would decide on half of it.
                try {
                    note(coordinator, favourite, move, unchanged, result);
                    // Only a move goes to the relay: a resume and a way back go to the station.
                    if (move.relayed() && INTERRUPTING.contains(result) && room.movedOut()) {
                        LOG.info("A room is left off the relay until it is played again room={}",
                            entry.get().key().value());
                    }
                    done.accept(result);
                } finally {
                    room.release();
                }
            }
        };
        ReloadSpec.Target loaded = titled(coordinator, favourite);
        ReloadSpec spec = new ReloadSpec(coordinator, loaded, move, guard, windows, plays, noted, may);
        Optional<CommandId> queued = queue.enqueue(entry.get().resource(), spec);
        if (queued.isEmpty()) {
            room.release();
            room.failed(unchanged);
        }
        return queued;
    }

    /** A station played by its number is loaded again under the title it was loaded with. */
    private ReloadSpec.Target titled(PlayerId coordinator, ReloadSpec.Target target) {
        Favourite copy = target.copy();
        return copy == null || !GlobalPlayer.isStation(copy) ? target : new ReloadSpec.Target(target.key(),
            target.alias(), target.uri(), directory.titles().titled(coordinator, copy));
    }

    private void note(PlayerId coordinator, ReloadSpec.Target favourite, ReloadSpec.Move move,
                             BooleanSupplier unchanged, ReloadSpec.Result result) {
        RelayRoom room = plays.rooms().of(coordinator);
        switch (result) {
            case SENT -> {
                // What was just set, until the speaker's event says so: the next tick must not act on the old address.
                room.media = address(favourite, move);
                room.settled();
                room.paid();
                if (!move.relayed()) {
                    room.onRelay(false);
                }
            }
            case HEARD -> {
                // As good as reported: nothing is owed it, and a later stop is someone's own. It waits as after any
                // reload that sent nothing, or a report that never comes would have it asked at every tick.
                room.heard(favourite.key(), plays.mark());
                room.paid();
                room.failed(unchanged);
            }
            case SKIPPED, FAILED, FELL_BACK, MOVED_ON -> room.failed(unchanged);
            case OWED -> {
                room.failed(unchanged);
                // A try of a debt keeps the debt it has, and never makes one afresh.
                if (!move.resume()) {
                    RelayDebts debts = plays.debts();
                    debts.owe(coordinator, favourite.key(), room.speaker.loaded(), debts.groupOf(coordinator));
                }
            }
            case WAIT -> {
                // Neither a failure nor a try: asked again once what is to run has run.
            }
            case RAMP -> {
                // Tried again when the ramp has ended.
            }
        }
        // A resume is neither a move nor a way off a station. Any other that may have interrupted the music counts,
        // and one back to the station says which station the room came off.
        if (!move.resume() && INTERRUPTING.contains(result)) {
            room.reloaded();
            if (!move.relayed()) {
                room.cameOff();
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
