package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one holder of whether each player is online and whether its API is disabled (STEP-4, "Player health",
 * ADR-0041). It is fed the result of every call to a player whatever its source (a command, a check, a full read, a
 * SUBSCRIBE or a renewal). A read of what is playing is not noted at all, success or failure: a reload sends on its
 * answer at once, and noting it takes this monitor (see {@code LinkedTransport.playing}).
 *
 * <p>Only a <em>check</em> (the probe of a player: its transport state, volume and mute) can count a timeout against
 * a player. A timeout of any other call, SUBSCRIBE and renewal included and whoever's deadline ended it, only asks for
 * a check. A check is silent when a call of it timed out and none was answered ({@link #silent}), and two silent
 * checks in a row, started at least {@link #SILENCE_APART} apart, mark the player offline. A hard failure (a refused
 * connection, no route, a reset that survived the client's one retry, a SUBSCRIBE or renewal that could not connect)
 * marks it offline at once. A 401 or 403 sets {@code apiDisabled}, logged once at WARN, and the next success clears
 * it.
 *
 * <p>Results are ordered by when their call or check started ({@link #mark}), never by when they ended: a silence or
 * a hard failure that started before the latest answer from the player (or before its address changed, or before it
 * was forgotten and tracked again) counts for nothing. A sign of life that is not our own answer (a NOTIFY accepted
 * for a live subscription, a discovery reply naming the player, {@link #signOfLife}) never brings a player online,
 * because it can be spoofed. It asks for a check at once, and it voids a silence of a check that started before it,
 * but at most once until the player answers, so repeated signs cannot hold a dead speaker online.
 *
 * <p>A player comes back online only on our own successful call (a SOAP answer, or a SUBSCRIBE or renewal accepted).
 * Only players the topology names are tracked; a call to any other is ignored.
 *
 * <p>A player going offline, and coming back, is logged at INFO (by its hashed id, never an address), not WARN:
 * portables sleep and players reboot, so offline is normal. A player that flaps gets at most one "offline" line per
 * {@link #LOG_GAP}. An offline inside the gap is held back, and the next update of that player after the gap (the
 * probe visits every visible player, offline ones too) writes it as "still offline" if the player is still offline,
 * so the log never ends on "back online" for a player that is not. A held-back offline that ended before then is
 * never written, and so is not followed by a "back" line.
 *
 * <p>The listener and the {@link Watcher} are told after the lock is released, and only to enqueue work.
 * {@link #mark} takes no lock at all: it is read between a reload's last read and its send.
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

    /**
     * What a player had been heard to say when a call or a check of it started.
     *
     * @param of what was known about the player, or null if it was not tracked
     * @param answers how many times it had answered or moved
     * @param signs how many signs of life it had shown
     * @param started the ticker's reading
     */
    record Mark(Object of, long answers, long signs, long started) {
    }

    /** Who decides when players are checked. Each call only enqueues: it never blocks and never throws. */
    interface Watcher {

        /**
         * A check is wanted: a call timed out, or a silent check needs a second.
         *
         * @param player the player
         */
        void ask(PlayerId player);

        /**
         * A check is wanted at once: the player showed a sign of life while it is in doubt.
         *
         * @param player the player
         */
        void askAtOnce(PlayerId player);

        /**
         * The player went offline or came back.
         *
         * @param player the player
         */
        void turned(PlayerId player);

        /**
         * The player is no longer tracked.
         *
         * @param player the player
         */
        void forgotten(PlayerId player);
    }

    private static final Logger LOG = LoggerFactory.getLogger(PlayerHealth.class);
    /** The least time between the starts of the two silent checks that mark a player offline. */
    static final Duration SILENCE_APART = Duration.ofSeconds(10);
    /** The least time between two "went offline" lines for one player. */
    static final Duration LOG_GAP = Duration.ofMinutes(1);
    private static final String STILL_OFFLINE = "A speaker is still offline; a change in the last "
        + LOG_GAP.toSeconds() + " s was not logged player={}";

    /** What is known about one player. */
    private static final class State {
        private boolean online;
        private boolean apiDisabled;
        /** Read without the lock by {@code mark}: how many answers and address changes there have been. */
        private volatile long answers;
        /** Read without the lock by {@code mark}: how many signs of life there have been. */
        private volatile long signs;
        /** Whether a silent check has been counted and the next one may mark the player offline. */
        private boolean silent;
        /** When the check that was counted started (the ticker's reading). */
        private long silentSince;
        /** Whether a sign of life has already voided a silence since the player last answered. */
        private boolean voided;
        private InetSocketAddress address;

        /** The player answered, or moved: what was started before counts for nothing. */
        private void heard() {
            answers++;
            silent = false;
            voided = false;
        }
        /** Whether the log last said this player is offline, so that its return is worth a line. */
        private boolean loggedOffline;
        /** Whether the player went offline and no line has said so yet (the gap was still running). */
        private boolean unloggedOffline;
        /** The end of the gap after an "offline" line; null until one has been written. */
        private Deadline quietUntil;
    }

    private final Map<PlayerId, State> players = new ConcurrentHashMap<>();
    private final Consumer<PlayerId> changed;
    private final LongSupplier ticker;
    private volatile Watcher watcher = new Watcher() {
        @Override
        public void ask(PlayerId player) {
            // No checks are wired up: nothing to do.
        }

        @Override
        public void askAtOnce(PlayerId player) {
            // No checks are wired up: nothing to do.
        }

        @Override
        public void turned(PlayerId player) {
            // No checks are wired up: nothing to do.
        }

        @Override
        public void forgotten(PlayerId player) {
            // No checks are wired up: nothing to do.
        }
    };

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
     * Who is told when a check is wanted.
     *
     * @param who the watcher
     */
    void watch(Watcher who) {
        this.watcher = who;
    }

    /**
     * Forgets the players that are not in the set.
     *
     * @param visible the players the topology names
     */
    void retain(Set<PlayerId> visible) {
        List<PlayerId> gone;
        synchronized (this) {
            gone = players.keySet().stream().filter(player -> !visible.contains(player)).toList();
            gone.forEach(players::remove);
        }
        gone.forEach(watcher::forgotten);
    }

    /**
     * Says whether a player is tracked.
     *
     * @param player the player
     * @return true if the topology names it
     */
    boolean tracks(PlayerId player) {
        return players.containsKey(player);
    }

    /**
     * Notes where a player is. A change of address clears the silence counted at the old one, and voids what was
     * started there.
     *
     * @param player the player
     * @param address the address the topology gives it
     */
    void address(PlayerId player, InetSocketAddress address) {
        synchronized (this) {
            State state = players.get(player);
            if (state == null) {
                return;
            }
            if (state.address != null && !state.address.equals(address)) {
                state.heard();
            }
            state.address = address;
        }
    }

    /**
     * Takes the mark that orders the result of a call or check which is about to start. It takes no lock and never
     * blocks.
     *
     * @param player the player
     * @return the mark
     */
    Mark mark(PlayerId player) {
        State state = players.get(player);
        return state == null ? new Mark(null, 0, 0, ticker.getAsLong())
            : new Mark(state, state.answers, state.signs, ticker.getAsLong());
    }

    /**
     * Feeds the rules with the result of a call to a player. A timeout only asks for a check.
     *
     * @param player the player
     * @param mark the mark taken before the call
     * @param result what the call came to
     */
    void record(PlayerId player, Mark mark, CallResult<?> result) {
        switch (result) {
            case CallResult.Ok<?> ok -> reachable(player);
            case CallResult.Refused<?> refused -> reachable(player);
            case CallResult.BadAnswer<?> bad -> answered(player);
            case CallResult.ApiDisabled<?> disabled -> apiDisabled(player);
            case CallResult.Unreachable<?> unreachable -> hardFailure(player, mark);
            case CallResult.TimedOut<?> timedOut -> timedOut(player);
        }
    }

    /**
     * As {@link #record(PlayerId, Mark, CallResult)}, for a call that has only just ended and nothing else is known
     * of.
     *
     * @param player the player
     * @param result what the call came to
     */
    void record(PlayerId player, CallResult<?> result) {
        record(player, mark(player), result);
    }

    /**
     * Our own call, SUBSCRIBE or renewal was answered: the player is online and its API is not disabled.
     *
     * @param player the player
     */
    void reachable(PlayerId player) {
        update(player, state -> {
            state.heard();
            state.online = true;
            state.apiDisabled = false;
        });
    }

    /**
     * The player answered with nothing that says it is usable.
     *
     * @param player the player
     */
    void answered(PlayerId player) {
        update(player, State::heard);
    }

    /**
     * A call, SUBSCRIBE or renewal could not connect. It counts for nothing if the player answered after it
     * started.
     *
     * @param player the player
     * @param mark the mark taken before the call
     */
    void hardFailure(PlayerId player, Mark mark) {
        update(player, state -> {
            if (state == mark.of() && state.answers == mark.answers()) {
                state.online = false;
                state.silent = false;
            }
        });
    }

    /**
     * As {@link #hardFailure(PlayerId, Mark)}, for a call that has only just ended.
     *
     * @param player the player
     */
    void hardFailure(PlayerId player) {
        hardFailure(player, mark(player));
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
            state.heard();
        });
    }

    /**
     * A call, SUBSCRIBE or renewal, not a check, ran out of time. It only asks for a check.
     *
     * @param player the player
     */
    void timedOut(PlayerId player) {
        if (tracks(player)) {
            watcher.ask(player);
        }
    }

    /**
     * A check was silent: a call of it timed out and none was answered. The second one in a row, started at least
     * {@link #SILENCE_APART} after the first, marks the player offline; until then another check is asked for. A check
     * that started before an answer, or before a sign of life (once until an answer), counts for nothing.
     *
     * @param player the player
     * @param mark the mark taken when the check started
     * @return true if this marked the player offline
     */
    boolean silent(PlayerId player, Mark mark) {
        boolean[] offline = {false};
        boolean[] again = {false};
        boolean[] atOnce = {false};
        update(player, state -> {
            if (state != mark.of() || state.answers != mark.answers() || !state.online) {
                return;
            }
            if (state.signs != mark.signs() && !state.voided) {
                state.voided = true;
                atOnce[0] = true;
            } else if (state.silent && mark.started() - state.silentSince >= SILENCE_APART.toNanos()) {
                state.silent = false;
                state.online = false;
                offline[0] = true;
            } else {
                if (!state.silent) {
                    state.silent = true;
                    state.silentSince = mark.started();
                }
                again[0] = true;
            }
        });
        if (atOnce[0]) {
            watcher.askAtOnce(player);
        }
        if (again[0]) {
            watcher.ask(player);
        }
        return offline[0];
    }

    /**
     * Something else says the player is alive: a NOTIFY on one of its live subscriptions, or a discovery reply that
     * names it. It never marks it online (it can be spoofed); if the player is offline or has a silent check counted,
     * a check is asked for at once.
     *
     * @param player the player
     */
    void signOfLife(PlayerId player) {
        boolean doubted;
        synchronized (this) {
            State state = players.get(player);
            if (state == null) {
                return;
            }
            state.signs++;
            doubted = !state.online || state.silent;
        }
        if (doubted) {
            watcher.askAtOnce(player);
        }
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
        boolean turned;
        String line = null;
        synchronized (this) {
            State state = players.get(player);
            if (state == null) {
                return;
            }
            boolean wasOnline = state.online;
            boolean wasDisabled = state.apiDisabled;
            rule.accept(state);
            turned = wasOnline != state.online;
            notify = turned || wasDisabled != state.apiDisabled;
            line = logLine(state, wasOnline);
        }
        if (line != null) {
            LOG.info(line, player.hashed());
        }
        if (turned) {
            watcher.turned(player);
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
