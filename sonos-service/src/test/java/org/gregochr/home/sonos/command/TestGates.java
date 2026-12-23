package org.gregochr.home.sonos.command;

import java.util.function.Supplier;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.room.RelayKey;

/** Gates in which a test makes something happen. */
final class TestGates {

    private TestGates() {
    }

    /** The real gate, with something happening to the household while the reload waits to get in, or inside it. */
    static RelayGate waiting(RelayRig relay, String where, Runnable meanwhile) {
        return new RelayGate() {
            @Override
            public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> closed) {
                if ("gate".equals(where)) {
                    meanwhile.run();
                }
                return relay.plays.send(coordinator, key, open, closed);
            }

            @Override
            public boolean closed() {
                return relay.plays.closed();
            }

            @Override
            public void took(String favouriteId, String alias, Favourite favourite) {
                if ("note".equals(where)) {
                    meanwhile.run();
                }
                relay.plays.took(favouriteId, alias, favourite);
            }
        };
    }

    /** An open gate that does something once what it let in has returned, and before it is let go. */
    static RelayGate beforeLettingGo(Runnable action) {
        return new RelayGate() {
            @Override
            public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> closed) {
                T value = open.get();
                action.run();
                return value;
            }

            @Override
            public boolean closed() {
                return false;
            }

            @Override
            public void took(String favouriteId, String alias, Favourite favourite) {
                // Nothing is kept.
            }
        };
    }
}
