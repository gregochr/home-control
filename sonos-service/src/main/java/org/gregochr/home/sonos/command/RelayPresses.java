package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;

/** The connection checks that follow a press of play (docs/STEP-11.md 3.5). */
final class RelayPresses {

    /** How long after a press its check may still be made, once a move's check is out of its way. */
    private static final long CHECKED_NANOS = Ticker.nanos(Duration.ofSeconds(30));

    private final RelayDirectory directory;
    private final RelayPlays plays;
    private final RecoveryGate gate;
    private final LongSupplier ticker;

    RelayPresses(RelayDirectory directory, RelayPlays plays, RecoveryGate gate, LongSupplier ticker) {
        this.directory = directory;
        this.plays = plays;
        this.gate = gate;
        this.ticker = ticker;
    }

    /**
     * A press of play on a room that holds a relay address is owed its music as a load would be: if the room is found
     * stopped, or has not begun in 10 s, the station's own address is given it. A debt already open is counted from the
     * press by the gate.
     */
    void check(PlayerId coordinator, RelayRoom room) {
        // One that loaded something has a check of its own. A press is checked only for the room that led it then:
        // if it has left the group since, what takes its station on is found from there, never a room that left.
        Optional<Intents.Intent> press = gate.pressed(coordinator,
            Math.max(room.pressSeen, room.speaker.loaded().seq()));
        Optional<RelayKey> key = RelayUris.key(room.media);
        if (press.isEmpty()) {
            return;
        }
        // While a move's check is open, the press waits for it: what that hears answers the move, not the press.
        if (room.check != null && room.owed == null) {
            room.pressWaited = press.get().at().seq();
            return;
        }
        room.pressSeen = press.get().at().seq();
        Mark at = press.get().at();
        boolean fresh = ticker.getAsLong() - at.at() < CHECKED_NANOS;
        // One that waited is let go if the group has changed since the press.
        boolean regrouped = room.pressWaited == room.pressSeen
            && !press.get().group().equals(plays.groupOf(coordinator));
        if (key.isPresent() && room.owed == null && fresh && !regrouped) {
            Optional<RelayStation> station = room.stationGivenFor(key.get()).or(() -> directory.served(key.get()));
            if (station.isPresent()) {
                room.check = new RelayRoom.Check(key.get(), station.get(), at.at(), at,
                    Deadline.after(ticker, gate.remaining(at)), press.get().group(), true, true);
            } else {
                // Played at an address nothing serves, as before left-over recovery: the Play is owed too.
                plays.debts().arm(coordinator, key.get(), at, false);
            }
        }
    }
}
