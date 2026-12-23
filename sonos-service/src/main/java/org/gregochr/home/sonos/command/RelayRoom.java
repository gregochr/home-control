package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.relay.RelayStation;

/**
 * What the relay knows of one coordinator, and what it still owes it (docs/STEP-11.md 3.5): what it was last heard
 * to hold, what it was played, the reloads sent to it, and each thing still to be done for it.
 */
final class RelayRoom {

    static final int RELOADS_MOST = 3;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final Duration DIRECT_FOR = Duration.ofHours(1);
    /** The first wait after a reload that did not happen; it doubles up to {@link #LONGEST_WAIT}. */
    static final Duration FIRST_WAIT = Duration.ofSeconds(5);
    static final Duration LONGEST_WAIT = Duration.ofSeconds(60);
    /** How long a reload that never answers holds the next one back. */
    static final Duration IN_FLIGHT = Duration.ofSeconds(30);
    /** The favourites last sent to the relay that shutdown still looks for: each costs one queued reload. */
    static final int REMEMBERED = 4;

    /** A favourite this service played here. */
    record Intent(String favouriteId, String uri, boolean relayed, boolean seen) {

        @Override
        public String toString() {
            return "Intent[redacted]";
        }
    }

    /** The station the room was given a relay address of, which may no longer be the directory's. */
    record Given(String favouriteId, RelayStation station) {
    }

    /** A speaker given a relay address that has not yet been seen to connect. */
    record Check(String favouriteId, RelayStation station, long since, Deadline due, BooleanSupplier unchanged,
                 boolean counted, boolean restamped) {

        /** The check after its miss has been counted. */
        Check missed() {
            return new Check(favouriteId, station, since, due, unchanged, true, restamped);
        }

        /** The check guarded from now: the room has been commanded since, so nothing may start it. */
        Check restamp(BooleanSupplier fromNow) {
            return new Check(favouriteId, station, since, due, fromNow, counted, true);
        }
    }

    /** Music this service stopped and has not started again. */
    record Owed(String favouriteId, BooleanSupplier unchanged, int tries) {

        Owed tried() {
            return new Owed(favouriteId, unchanged, tries + 1);
        }
    }

    /** A move to the relay that waits for the room to be ready for it. */
    record Pending(String favouriteId, BooleanSupplier unchanged) {
    }

    private final LongSupplier ticker;
    private final Deque<Deadline> reloads = new ArrayDeque<>();
    private final Set<String> sent = new LinkedHashSet<>();
    private Deadline directUntil;
    private Deadline inFlight;
    private Deadline waitUntil;
    private BooleanSupplier waitingSince;
    private int strikes;
    /** Whether a learning read or a wait for audio runs for this coordinator now. */
    boolean working;
    /** What the player last reported: a relay address as it is. */
    volatile String media;
    volatile TransportState transport;
    volatile TransportState firstTransport;
    /** Whether its first report named a relay address this service did not give it. */
    volatile boolean leftOver;
    int recoveries;
    volatile Intent intent;
    volatile Given given;
    volatile Check check;
    volatile Owed owed;
    volatile Pending pending;

    RelayRoom(LongSupplier ticker) {
        this.ticker = ticker;
    }

    /** Claims the room for one learning read or wait for audio; false if one runs already. */
    synchronized boolean startWork() {
        boolean free = !working;
        working = true;
        return free;
    }

    synchronized void endWork() {
        working = false;
    }

    /** Changes the check, unless another has taken its place. */
    /**
     * A favourite's relay address is about to be sent here. The note is kept when the send ends, however it ends: a
     * call that failed or timed out may still have set the address, and no report of it need have come.
     */
    synchronized void sending(String favouriteId) {
        sent.remove(favouriteId);
        sent.add(favouriteId);
        if (sent.size() > REMEMBERED) {
            sent.remove(sent.iterator().next());
        }
    }

    synchronized Set<String> sentToRelay() {
        return new LinkedHashSet<>(sent);
    }

    synchronized void swapCheck(Check expected, Check next) {
        if (check == expected) {
            check = next;
        }
    }

    /**
     * Ends whatever was still to be done: the room has just been played.
     *
     * @param played the favourite played, or null if it was something else
     */
    synchronized void played(Intent played) {
        intent = played;
        leftOver = false;
        check = null;
        owed = null;
        pending = null;
        inFlight = null;
        settled();
    }

    /**
     * A speaker reported what it is loaded with: once it has shown what was started, anything else ends the note.
     */
    synchronized void observed(String uri) {
        if (intent == null) {
            return;
        }
        boolean same = RelayUris.sameMedia(intent.uri(), uri)
            || RelayUris.favouriteId(uri).filter(intent.favouriteId()::equals).isPresent();
        if (same) {
            intent = new Intent(intent.favouriteId(), intent.uri(), intent.relayed(), true);
        } else if (intent.seen()) {
            intent = null;
        }
    }

    /** The room was given a relay address of the station. */
    void give(String favouriteId, RelayStation station) {
        given = new Given(favouriteId, station);
    }

    /** A reload moved the room onto the relay, or back to its station. */
    synchronized void onRelay(boolean relayed) {
        if (intent != null) {
            intent = new Intent(intent.favouriteId(), intent.uri(), relayed, intent.seen());
        }
    }

    /** Changes the debt, unless it has been paid or replaced. */
    synchronized void swapOwed(Owed expected, Owed next) {
        if (owed == expected) {
            owed = next;
        }
    }

    /** The room has been heard playing: nothing is owed it. */
    synchronized void paid() {
        owed = null;
    }

    /** Remembers that the room is owed its music; the tries already made at it are kept. */
    synchronized void owe(String favouriteId, BooleanSupplier unchanged) {
        if (owed == null || !owed.favouriteId().equals(favouriteId) || !owed.unchanged().getAsBoolean()) {
            owed = new Owed(favouriteId, unchanged, 0);
        }
    }

    synchronized boolean busy() {
        return inFlight != null && !inFlight.hasPassed();
    }

    /** Whether a reload that did not happen is still being left alone; a new command ends the wait. */
    synchronized boolean backingOff() {
        if (waitUntil == null || waitUntil.hasPassed()) {
            return false;
        }
        if (!waitingSince.getAsBoolean()) {
            settled();
            return false;
        }
        return true;
    }

    synchronized void claim() {
        inFlight = Deadline.after(ticker, IN_FLIGHT);
    }

    synchronized void release() {
        inFlight = null;
    }

    /** A reload did not happen: 5, 10, 20, 40, then every 60 s. */
    synchronized void failed(BooleanSupplier unchanged) {
        Duration wait = FIRST_WAIT.multipliedBy(1L << Math.min(strikes, 8));
        strikes++;
        waitUntil = Deadline.after(ticker, wait.compareTo(LONGEST_WAIT) > 0 ? LONGEST_WAIT : wait);
        waitingSince = unchanged;
    }

    synchronized void settled() {
        strikes = 0;
        waitUntil = null;
    }

    /** A reload was sent: the third in 15 minutes leaves the room direct for an hour. */
    synchronized void reloaded() {
        prune();
        reloads.add(Deadline.after(ticker, WINDOW));
        if (reloads.size() >= RELOADS_MOST) {
            reloads.clear();
            directUntil = Deadline.after(ticker, DIRECT_FOR);
        }
    }

    synchronized boolean direct() {
        return directUntil != null && !directUntil.hasPassed();
    }

    /** Whether the room may be moved to the relay: only if a reload back would still fit within the limit. */
    synchronized boolean mayMove() {
        prune();
        return !direct() && reloads.size() + 2 <= RELOADS_MOST;
    }

    private void prune() {
        reloads.removeIf(Deadline::hasPassed);
    }
}
