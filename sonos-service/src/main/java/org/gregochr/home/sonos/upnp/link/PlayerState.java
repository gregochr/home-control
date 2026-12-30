package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicLong;
import org.gregochr.home.platform.core.time.Deadline;

/**
 * What {@link PlayerHealth} knows about one player. Everything is guarded by that class's monitor, except that
 * {@code answers} and {@code signs} are read without it.
 */
final class PlayerState {

    /** What a silent check comes to: nothing, another check now or in its turn, or the player offline. */
    enum Silence {
        NOTHING, ASK, ASK_AT_ONCE, OFFLINE
    }

    boolean online;
    boolean apiDisabled;
    /** Whether any contact has succeeded or failed: until then neither of the two above says anything. */
    boolean contacted;
    /** Whether its API has answered, without which {@code apiDisabled} says nothing. */
    boolean apiAnswered;
    /** Read without the lock by {@code mark}: how many answers and address changes there have been. */
    final AtomicLong answers = new AtomicLong();
    /** Read without the lock by {@code mark}: how many signs of life there have been. */
    final AtomicLong signs = new AtomicLong();
    /** Whether a silent check has been counted and the next one may mark the player offline. */
    boolean silent;
    /** When the check that was counted started (the ticker's reading). */
    long silentSince;
    /** Whether a sign of life has already voided something since the player last answered. */
    private boolean voided;
    /** How many signs there had been when it did: what started before that many is void too. */
    private long voidedSigns;
    /** Whether a silence or a hard failure has been counted. */
    private boolean doubted;
    /** The latest start of any that was (the ticker's reading). */
    private long doubtedAt;
    InetSocketAddress address;
    long bootSeq;
    /** Whether the log last said this player is offline, so that its return is worth a line. */
    boolean loggedOffline;
    /** Whether the player went offline and no line has said so yet (the gap was still running). */
    boolean unloggedOffline;
    /** The end of the gap after an "offline" line; null until one has been written. */
    Deadline quietUntil;

    /** The player answered, or moved: what was started before counts for nothing. */
    void heard() {
        answers.incrementAndGet();
        silent = false;
        voided = false;
    }

    /**
     * Says whether a sign of life voids a failure or a silence: one that came after it started, and only the
     * first such sign until the player answers.
     */
    boolean voids(PlayerHealth.Mark mark) {
        long seen = signs.get();
        if (seen == mark.signs() || voided && mark.signs() >= voidedSigns) {
            return false;
        }
        if (!voided) {
            voided = true;
            voidedSigns = seen;
        }
        return true;
    }

    /** Notes a counted silence or hard failure. */
    void doubt(long started) {
        if (!doubted || started - doubtedAt > 0) {
            doubtedAt = started;
        }
        doubted = true;
    }

    /** Whether an answer to what started at the mark is out of date. */
    boolean outdates(PlayerHealth.Mark mark) {
        return this != mark.of() || doubted && doubtedAt - mark.started() > 0;
    }

    /** What a silent check comes to for a player, changing its state. */
    Silence silence(PlayerHealth.Mark mark) {
        if (this != mark.of()) {
            return Silence.NOTHING;
        }
        if (answers.get() != mark.answers()) {
            return Silence.ASK;
        }
        // one never heard of counts too: two silences are how it becomes known to be offline
        if (!online && contacted) {
            return Silence.NOTHING;
        }
        if (voids(mark)) {
            return Silence.ASK_AT_ONCE;
        }
        doubt(mark.started());
        if (silent && mark.started() - silentSince >= PlayerHealth.SILENCE_APART.toNanos()) {
            silent = false;
            online = false;
            contacted = true;
            return Silence.OFFLINE;
        }
        if (!silent) {
            silent = true;
            silentSince = mark.started();
        }
        return Silence.ASK;
    }
}
