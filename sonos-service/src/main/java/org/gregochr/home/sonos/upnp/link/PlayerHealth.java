package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The one holder of whether each player is online and whether its API is disabled (STEP-4, "Player health",
 * ADR-0043). It is fed the result of every call to a player whatever its source (a command, a check, a full read, a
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
 * <p>Results are ordered by when their call started or their check was claimed ({@link #mark}), never by when they
 * ran or ended. A silence or
 * a hard failure that started before the latest answer from the player (or before its address changed, or before it
 * was forgotten and tracked again) counts for nothing, and a check is asked for instead. An answer that started
 * before a counted silence or hard failure, or before the player was forgotten and tracked again, does not bring it
 * online either; again a check is asked for, and it decides.
 *
 * <p>A sign of life that is not our own answer (a NOTIFY accepted for a live subscription, a discovery reply naming
 * the player, {@link #signOfLife}) never brings a player online, because it can be spoofed. It asks for a check at
 * once, and it voids a silence or a hard failure of what started before it, but only for one sign until the player
 * answers, so repeated signs cannot hold a dead speaker online.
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
 * <p>The listener and the {@link HealthWatcher} are told after the lock is released, and only to enqueue work.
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
     * What a player had been heard to say when a call of it started, or a check of it was claimed.
     *
     * @param of what was known about the player, or null if it was not tracked
     * @param answers how many times it had answered or moved
     * @param signs how many signs of life it had shown
     * @param started the ticker's reading
     */
    record Mark(Object of, long answers, long signs, long started) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(PlayerHealth.class);
    /** The least time between the starts of the two silent checks that mark a player offline. */
    static final Duration SILENCE_APART = Duration.ofSeconds(10);
    /** The least time between two "went offline" lines for one player. */
    static final Duration LOG_GAP = Duration.ofMinutes(1);
    private static final String STILL_OFFLINE = "A speaker is still offline; a change in the last "
        + LOG_GAP.toSeconds() + " s was not logged player={}";

    private final Map<PlayerId, PlayerState> players = new ConcurrentHashMap<>();
    private final Consumer<PlayerId> changed;
    private final LongSupplier ticker;
    /** Whether any player has ever been tracked. */
    private boolean trackedAny;
    private volatile HealthWatcher watcher = HealthWatcher.NONE;
    private volatile BiConsumer<List<PlayerId>, Boolean> unusable = (players, nobodyLeft) -> { };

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
            boolean added = players.putIfAbsent(player, new PlayerState()) == null;
            trackedAny |= added;
            return added;
        }
    }

    /**
     * Who is told when a check is wanted.
     *
     * @param who the watcher
     */
    void watch(HealthWatcher who) {
        this.watcher = who;
    }

    /**
     * Who is told of a change that left a player unusable, before the listener is: what was decided with the change,
     * however soon the player is back, and whether with it {@link #somebodyLeft} ended. It is told under this
     * object's lock, so that no player can be heard to be back before it has returned: it must only take note, and
     * never call back here from another thread.
     *
     * @param who told the players that became unusable or left the topology, and whether with that no player is
     *     usable any more
     */
    void onUnusable(BiConsumer<List<PlayerId>, Boolean> who) {
        this.unusable = who;
    }

    /**
     * Takes the players a topology names, in one step: those it no longer names are forgotten and those it names for
     * the first time are tracked, so that no result of a check comes between the two.
     *
     * @param named the players the topology names
     * @return those not known before, in the order given
     */
    List<PlayerId> follow(Collection<PlayerId> named) {
        List<PlayerId> gone;
        List<PlayerId> appeared;
        synchronized (this) {
            boolean before = somebodyLeft();
            gone = players.keySet().stream().filter(player -> !named.contains(player)).toList();
            gone.forEach(players::remove);
            appeared = named.stream().filter(this::track).toList();
            if (!gone.isEmpty()) {
                unusable.accept(gone, before && !somebodyLeft());
            }
        }
        gone.forEach(watcher::forgotten);
        return appeared;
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
     * Notes where a player is and how often it has started. A change of address clears the silence counted at the old
     * one, and voids what was started there. A player that is offline and has moved or restarted is checked at once:
     * its subscriptions are gone, so it can give no sign of life.
     *
     * @param player the player
     * @param address the address the topology gives it
     * @param bootSeq the boot sequence number the topology gives it
     */
    void located(PlayerId player, InetSocketAddress address, long bootSeq) {
        boolean lost = false;
        synchronized (this) {
            PlayerState state = players.get(player);
            if (state == null) {
                return;
            }
            if (state.address != null) {
                boolean moved = !state.address.equals(address);
                if (moved) {
                    state.heard();
                }
                lost = !state.online && (moved || state.bootSeq != bootSeq);
            }
            state.address = address;
            state.bootSeq = bootSeq;
        }
        if (lost) {
            watcher.askAtOnce(player);
        }
    }

    /**
     * Takes the mark that orders the result of a call which is about to start, or of a check which has just been
     * claimed: everything in it is of this one moment. It takes no lock and never blocks.
     *
     * @param player the player
     * @return the mark
     */
    Mark mark(PlayerId player) {
        PlayerState state = players.get(player);
        return state == null ? new Mark(null, 0, 0, ticker.getAsLong())
            : new Mark(state, state.answers.get(), state.signs.get(), ticker.getAsLong());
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
            case CallResult.Ok<?> ok -> reachable(player, mark);
            case CallResult.Refused<?> refused -> reachable(player, mark);
            case CallResult.BadAnswer<?> bad -> answered(player, mark);
            case CallResult.ApiDisabled<?> disabled -> apiDisabled(player, mark);
            case CallResult.Unreachable<?> unreachable -> hardFailure(player, mark);
            case CallResult.TimedOut<?> timedOut -> timedOut(player);
        }
    }

    /**
     * Our own call, SUBSCRIBE or renewal was answered: the player is online and its API is not disabled. An answer
     * that is out of date changes nothing and asks for a check.
     *
     * @param player the player
     * @param mark the mark taken before the call
     */
    void reachable(PlayerId player, Mark mark) {
        answer(player, mark, state -> {
            state.online = true;
            state.apiDisabled = false;
            state.apiAnswered = true;
        });
    }

    /**
     * The player answered with nothing that says it is usable.
     *
     * @param player the player
     * @param mark the mark taken before the call
     */
    void answered(PlayerId player, Mark mark) {
        answer(player, mark, state -> { });
    }

    /**
     * A call, SUBSCRIBE or renewal answered 401 or 403.
     *
     * @param player the player
     * @param mark the mark taken before the call
     */
    void apiDisabled(PlayerId player, Mark mark) {
        update(player, state -> {
            if (!state.apiDisabled) {
                LOG.warn("A speaker answered 401 or 403; check Connection Security in the Sonos app "
                    + "(docs/SETUP.md) player={}", player.hashed());
            }
            state.apiDisabled = true;
            state.apiAnswered = true;
            state.contacted = true;
        });
        answered(player, mark);
    }

    private void answer(PlayerId player, Mark mark, Consumer<PlayerState> rule) {
        boolean[] outdated = {false};
        update(player, state -> {
            if (state.outdates(mark)) {
                outdated[0] = true;
            } else {
                state.heard();
                state.contacted = true;
                rule.accept(state);
            }
        });
        if (outdated[0]) {
            watcher.ask(player);
        }
    }

    /**
     * A call, SUBSCRIBE or renewal could not connect: the player is offline, unless it answered after the call
     * started, or a sign of life voids the failure. Either way a check is then asked for.
     *
     * @param player the player
     * @param mark the mark taken before the call
     * @return true if the failure counted
     */
    boolean hardFailure(PlayerId player, Mark mark) {
        boolean[] counted = {false};
        boolean[] outdated = {false};
        boolean[] voided = {false};
        update(player, state -> {
            if (state != mark.of() || state.answers.get() != mark.answers()) {
                outdated[0] = true;
            } else if (state.voids(mark)) {
                voided[0] = true;
            } else {
                state.online = false;
                state.contacted = true;
                state.silent = false;
                state.doubt(mark.started());
                counted[0] = true;
            }
        });
        if (voided[0]) {
            watcher.askAtOnce(player);
        }
        if (outdated[0]) {
            watcher.ask(player);
        }
        return counted[0];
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
     * claimed before an answer, or before a sign of life that voids it, counts for nothing, and another is asked for.
     * The caller reports silence only for a check that had no answer of its own.
     *
     * @param player the player
     * @param mark the mark taken when the check was claimed
     * @return true if this marked the player offline
     */
    boolean silent(PlayerId player, Mark mark) {
        PlayerState.Silence[] counted = {PlayerState.Silence.NOTHING};
        update(player, state -> counted[0] = state.silence(mark));
        if (counted[0] == PlayerState.Silence.ASK_AT_ONCE) {
            watcher.askAtOnce(player);
        }
        if (counted[0] == PlayerState.Silence.ASK) {
            watcher.ask(player);
        }
        return counted[0] == PlayerState.Silence.OFFLINE;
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
            PlayerState state = players.get(player);
            if (state == null) {
                return;
            }
            state.signs.incrementAndGet();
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
            PlayerState state = players.get(player);
            return state == null ? PlayerStatus.UNCONTACTED : new PlayerStatus(
                Known.of(state.online).onlyIf(state.contacted),
                Known.of(state.apiDisabled).onlyIf(state.apiAnswered));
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
            for (PlayerState state : players.values()) {
                online += state.online ? 1 : 0;
                disabled += state.apiDisabled ? 1 : 0;
            }
            return new Counts(players.size(), online, disabled);
        }
    }

    private void update(PlayerId player, Consumer<PlayerState> rule) {
        boolean notify;
        boolean turned;
        String line = null;
        synchronized (this) {
            PlayerState state = players.get(player);
            if (state == null) {
                return;
            }
            boolean wasOnline = state.online;
            boolean wasDisabled = state.apiDisabled;
            boolean wasContacted = state.contacted;
            boolean before = somebodyLeft();
            rule.accept(state);
            turned = wasOnline != state.online;
            notify = turned || wasDisabled != state.apiDisabled || wasContacted != state.contacted;
            line = logLine(state, wasOnline);
            if (notify && !usable(player)) {
                unusable.accept(List.of(player), before && !somebodyLeft());
            }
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

    /**
     * Whether there is still somebody to read the household from (ADR-0045): a player that is usable, or one there is
     * no word of yet, or none has been tracked at all. Nobody is left by the change that ends it.
     *
     * @return false once every player is known to be of no use
     */
    boolean somebodyLeft() {
        synchronized (this) {
            return !trackedAny || players.values().stream().anyMatch(state -> !state.contacted)
                || players.keySet().stream().anyMatch(this::usable);
        }
    }

    /** What to log about a player after an update, and the bookkeeping that goes with it (the lock is held). */
    private String logLine(PlayerState state, boolean wasOnline) {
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
