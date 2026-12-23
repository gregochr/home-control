package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Decides, from the result of every call to a player whatever its source (a command, the probe, a full read, a
 * SUBSCRIBE or a renewal), whether the player is online and whether its API is disabled (STEP-4, "Player health").
 * A read of what is playing is not noted at all, success or failure: a reload sends on its answer at once, and
 * noting it takes this monitor (see {@code LinkedTransport.playing}).
 *
 * <p>A hard failure marks the player offline at once: a refused connection, no route, a reset that survived the
 * client's one retry, a SUBSCRIBE or renewal that could not connect, or two consecutive timeouts that each ran
 * their own full deadline. A call cut short by a command's deadline never counts. A player comes back online only on
 * our own successful call (a SOAP answer, or a SUBSCRIBE or renewal accepted), never because of a NOTIFY: nothing
 * here takes a NOTIFY. A 401 or 403 sets {@code apiDisabled}, logged once at WARN, and the next success clears it.
 * Only players the topology names are tracked; a call to any other is ignored.
 *
 * <p>A player going offline, and coming back, is logged at INFO (by its hashed id, never an address), not WARN:
 * portables sleep and players reboot, so offline is normal. A player that flaps gets at most one "offline" line per
 * {@link #LOG_GAP}. An offline inside the gap is held back, and the next update of that player after the gap (the
 * probe visits every visible player, offline ones too) writes it as "still offline" if the player is still offline,
 * so the log never ends on "back online" for a player that is not. A held-back offline that ended before then is
 * never written, and so is not followed by a "back" line.
 *
 * <p>The listener is told after the lock is released, and only to enqueue work.
 */
final class PlayerHealth {

    /**
     * How many players are known, online and with the API disabled.
     *
     * @param players the tracked players
     * @param online those that are online
     * @param apiDisabled those whose API answered 401 or 403
     */
    record Counts(int players, int online, int apiDisabled) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(PlayerHealth.class);
    private static final int TIMEOUTS_FOR_OFFLINE = 2;
    /** The least time between two "went offline" lines for one player. */
    static final Duration LOG_GAP = Duration.ofMinutes(1);
    private static final String STILL_OFFLINE = "A speaker is still offline; a change in the last "
        + LOG_GAP.toSeconds() + " s was not logged player={}";

    /** What is known about one player. */
    private static final class State {
        private boolean online;
        private boolean apiDisabled;
        private int timeouts;
        /** Whether the log last said this player is offline, so that its return is worth a line. */
        private boolean loggedOffline;
        /** Whether the player went offline and no line has said so yet (the gap was still running). */
        private boolean unloggedOffline;
        /** The end of the gap after an "offline" line; null until one has been written. */
        private Deadline quietUntil;
    }

    private final Map<PlayerId, State> players = new HashMap<>();
    private final Consumer<PlayerId> changed;
    private final LongSupplier ticker;

    PlayerHealth(Consumer<PlayerId> changed, LongSupplier ticker) {
        this.changed = changed;
        this.ticker = ticker;
    }

    /**
     * Notes that a player is in the topology. It starts offline, until a call of ours reaches it.
     *
     * @param player the player
     * @return true if the player was not known before
     */
    boolean track(PlayerId player) {
        synchronized (this) {
            return players.putIfAbsent(player, new State()) == null;
        }
    }

    /**
     * Forgets the players that are not in the set.
     *
     * @param visible the players the topology names
     */
    void retain(Set<PlayerId> visible) {
        synchronized (this) {
            players.keySet().retainAll(visible);
        }
    }

    /**
     * Feeds the rules with the result of a call to a player.
     *
     * @param player the player
     * @param result what the call came to
     */
    void record(PlayerId player, CallResult<?> result) {
        switch (result) {
            case CallResult.Ok<?> ok -> reachable(player);
            case CallResult.Refused<?> refused -> reachable(player);
            case CallResult.BadAnswer<?> bad -> update(player, state -> state.timeouts = 0);
            case CallResult.ApiDisabled<?> disabled -> apiDisabled(player);
            case CallResult.Unreachable<?> unreachable -> hardFailure(player);
            case CallResult.TimedOut<?> timedOut -> {
                if (timedOut.ownDeadline()) {
                    timedOut(player);
                }
            }
        }
    }

    /**
     * Our own call, SUBSCRIBE or renewal was answered: the player is online and its API is not disabled.
     *
     * @param player the player
     */
    void reachable(PlayerId player) {
        update(player, state -> {
            state.timeouts = 0;
            state.online = true;
            state.apiDisabled = false;
        });
    }

    /**
     * A call, SUBSCRIBE or renewal could not connect.
     *
     * @param player the player
     */
    void hardFailure(PlayerId player) {
        update(player, state -> {
            state.online = false;
            state.timeouts = 0;
        });
    }

    /**
     * A call, SUBSCRIBE or renewal answered 401 or 403.
     *
     * @param player the player
     */
    void apiDisabled(PlayerId player) {
        update(player, state -> {
            if (!state.apiDisabled) {
                LOG.warn("A speaker answered 401 or 403; check Connection Security in the Sonos app "
                    + "(docs/SETUP.md) player={}", player.hashed());
            }
            state.apiDisabled = true;
            state.timeouts = 0;
        });
    }

    /**
     * A call ran its own full deadline without an answer. The second one in a row marks the player offline.
     *
     * @param player the player
     */
    void timedOut(PlayerId player) {
        update(player, state -> {
            state.timeouts++;
            if (state.timeouts >= TIMEOUTS_FOR_OFFLINE) {
                state.online = false;
            }
        });
    }

    /**
     * Says what is known about a player.
     *
     * @param player the player
     * @return its status; a player nothing is known about is offline
     */
    PlayerStatus status(PlayerId player) {
        synchronized (this) {
            State state = players.get(player);
            return state == null ? new PlayerStatus(false, false) : new PlayerStatus(state.online, state.apiDisabled);
        }
    }

    /**
     * Whether a player can be subscribed to, read and used as the anchor: online, and its API not disabled. The one
     * rule for the subscriptions, the reconciliation and the favourites anchor.
     *
     * @param player the player
     * @return true if it is usable
     */
    boolean usable(PlayerId player) {
        return status(player).usable();
    }

    /**
     * Counts the tracked players.
     *
     * @return the counts
     */
    Counts counts() {
        synchronized (this) {
            int online = 0;
            int disabled = 0;
            for (State state : players.values()) {
                online += state.online ? 1 : 0;
                disabled += state.apiDisabled ? 1 : 0;
            }
            return new Counts(players.size(), online, disabled);
        }
    }

    private void update(PlayerId player, Consumer<State> rule) {
        boolean notify;
        String line = null;
        synchronized (this) {
            State state = players.get(player);
            if (state == null) {
                return;
            }
            boolean wasOnline = state.online;
            boolean wasDisabled = state.apiDisabled;
            rule.accept(state);
            notify = wasOnline != state.online || wasDisabled != state.apiDisabled;
            line = logLine(state, wasOnline);
        }
        if (line != null) {
            LOG.info(line, player.hashed());
        }
        if (notify) {
            changed.accept(player);
        }
    }

    /** What to log about a player after an update, and the bookkeeping that goes with it (the lock is held). */
    private String logLine(State state, boolean wasOnline) {
        if (state.online) {
            state.unloggedOffline = false;
            if (state.loggedOffline) {
                state.loggedOffline = false;
                return "A speaker is back online player={}";
            }
            return null;
        }
        if (!wasOnline && !state.unloggedOffline) {
            return null;
        }
        if (state.quietUntil != null && !state.quietUntil.hasPassed()) {
            state.unloggedOffline = true;
            return null;
        }
        state.unloggedOffline = false;
        state.loggedOffline = true;
        state.quietUntil = Deadline.after(ticker, LOG_GAP);
        return wasOnline ? "A speaker went offline player={}"
            : STILL_OFFLINE;
    }
}
