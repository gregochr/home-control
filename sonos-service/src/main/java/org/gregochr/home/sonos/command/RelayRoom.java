package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.KeptVersions;
import org.gregochr.home.sonos.room.RelayKey;
import org.gregochr.home.sonos.room.RelayUris;
import org.gregochr.home.sonos.room.StationId;
import org.gregochr.home.sonos.room.StationIds;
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
    /**
     * How long a reload that is queued and never run holds the next one back. One that runs holds it back until it
     * ends, however long its calls take.
     */
    static final Duration IN_FLIGHT = Duration.ofSeconds(30);
    /** The favourite versions last sent to the relay that shutdown still looks for: each costs one queued reload. */
    static final int REMEMBERED = 4;
    /** How long late reports are waited for after a group change, before a debt is given up. */
    static final Duration GRACE = Duration.ofSeconds(10);

    /** A favourite this service played here. */
    record Intent(String favouriteId, String uri, boolean relayed, boolean seen) {

        /** The identity of the station the favourite plays. */
        StationId station() {
            return StationIds.of(favouriteId, uri);
        }

        @Override
        public String toString() {
            return "Intent[redacted]";
        }
    }

    /** The station the room was last given, or seen on: it may no longer be the directory's. */
    record Given(RelayKey key, RelayStation station) {
    }

    /**
     * A speaker given a relay address that has not yet been seen to connect.
     *
     * @param since when the send began, to look for a connection from
     * @param load the load's stamp
     * @param group the players of the group when the check was made
     * @param pressed whether it follows a press of play, which the connection test says nothing of
     */
    record Check(RelayKey key, RelayStation station, long since, Mark load, Deadline due, Set<PlayerId> group,
                 boolean counted, boolean pressed) {

        /** The check as its load goes out: not due until the load has ended. */
        Check sent(Mark stamp) {
            return new Check(key, station, since, stamp, null, group, false, false);
        }

        /** The check once its load has ended: due from then. */
        Check due(Deadline by) {
            return new Check(key, station, since, load, by, group, counted, pressed);
        }

        /** The check after its miss has been counted. */
        Check missed() {
            return new Check(key, station, since, load, due, group, true, pressed);
        }
    }

    /** The last report of the room playing a relay address: which, and when. */
    record Heard(RelayKey key, Mark at) {
    }

    /** Music this service stopped and has not started again. */
    record Owed(RelayKey key, RecoveryGate.Cause cause, int tries, Standing standing, Spell spell) {

        Owed(RelayKey key, RecoveryGate.Cause cause, int tries, Standing standing) {
            this(key, cause, tries, standing, null);
        }

        Owed tried() {
            return new Owed(key, cause, tries + 1, standing, spell);
        }

        Owed standing(Standing next) {
            return new Owed(key, cause, tries, next, spell);
        }

        Owed spell(RecoveryGate.Cause since, Spell next) {
            return new Owed(key, since, tries, standing, next);
        }
    }

    /**
     * A debt made because the speaker was lost to us, not by a load. {@code address} is what it was then known to
     * hold, or null where the debt was a load's to begin with; {@code unspoken} until its first word after;
     * {@code unheard} where only its listener was lost.
     */
    record Spell(String address, boolean unspoken, boolean unheard) {
    }

    /**
     * How a debt stands. {@code known} are the players that have been in its owner's group, {@code group} the group
     * last seen. After the group changed, the address went from the owner or a direct read found it gone
     * ({@code doubted}), reports are waited for until {@code grace} has passed; null if none of these has happened.
     * {@code away}: the owner was last seen led by another.
     */
    record Standing(Set<PlayerId> group, Set<PlayerId> known, Deadline grace, boolean doubted, boolean away) {

        boolean waiting() {
            return grace != null && !grace.hasPassed();
        }
    }

    /** A move to the relay that waits for the room to be ready for it. */
    record Pending(StationId station, BooleanSupplier unchanged) {
    }

    /** The moves to the relay one play allows, however long it lasts. */
    static final int MOVES_MOST = 2;

    /** What its speaker has been known to do, and what our own loads have done to it. */
    final SpeakerHistory speaker = new SpeakerHistory();
    private final LongSupplier ticker;
    private final Deque<Deadline> reloads = new ArrayDeque<>();
    private final Set<RelayKey> sent = new LinkedHashSet<>();
    /** The moves to the relay that may have interrupted the music, since the room was last played. */
    private int movesOut;
    private Deadline directUntil;
    private Deadline inFlight;
    private boolean running;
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
    /** A check made for a relay address whose load has not gone out yet. */
    volatile Check coming;
    volatile Owed owed;
    /** The ticker reading since which a room on the relay has had no listener, or null. */
    Long deafSince;
    /** The last ending found stuck that a debt has been made for. */
    volatile long stuckAt = Long.MIN_VALUE;
    /** The debt whose load was found to have left the room without its music. */
    private volatile RecoveryGate.Cause lostLoad;
    volatile Pending pending;
    /** The last press of play, by number, that a check has been made for. */
    long pressSeen;
    /** The last press of play, by number, that waited for a check of a load to be done with. */
    long pressWaited;
    /** The number of the stop being judged, or last judged. */
    long judging;
    /** The name a play or a move of the room's was last offered, or null. */
    volatile RelayKey offered;
    private Heard heard;
    /** The station the room last came off, or could not reach: it is not moved to that one again. */
    volatile RelayStation left;
    /** After a read of this room's that failed or did not match, when the same station may be read for it again. */
    final KeptVersions<Deadline> readAfter = new KeptVersions<>();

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

    /**
     * A favourite's relay address is about to be sent here. The note is kept when the send ends, however it ends: a
     * call that failed or timed out may still have set the address, and no report of it need have come.
     */
    synchronized void sending(RelayKey key) {
        sent.remove(key);
        sent.add(key);
        if (sent.size() > REMEMBERED) {
            sent.remove(sent.iterator().next());
        }
    }

    /** Every name this room is on, or was given and may still be starting: none of them may be forgotten. */
    synchronized Set<RelayKey> namesInUse() {
        Set<RelayKey> names = new LinkedHashSet<>(sent);
        RelayUris.key(media).ifPresent(names::add);
        Optional.ofNullable(offered).ifPresent(names::add);
        Given last = given;
        Check due = check;
        Owed debt = owed;
        if (last != null) {
            names.add(last.key());
        }
        if (due != null) {
            names.add(due.key());
        }
        if (debt != null) {
            names.add(debt.key());
        }
        return names;
    }

    /** The room is being given the name. */
    void offer(RelayKey key) {
        offered = key;
    }

    /** The room was taken off the station it was last given or seen on; a room given none notes nothing. */
    synchronized void cameOff() {
        Given last = given;
        if (last != null) {
            left = last.station();
        }
    }

    /** The room came off this station, or could not be given it: it is not moved to it again. */
    synchronized void leftOff(RelayStation station) {
        left = station;
    }

    /**
     * The station was learned again, so a room of it that came off may be moved once more. The room's note is asked
     * under the lock it is changed under, so that the two cannot be split.
     */
    synchronized void learnedAgain(StationId identity) {
        if (intent != null && identity.equals(intent.station())) {
            left = null;
        }
    }

    synchronized boolean working() {
        return working;
    }

    synchronized Set<RelayKey> sentToRelay() {
        return new LinkedHashSet<>(sent);
    }

    /** Notes a report that the room plays this relay address. */
    synchronized void heard(RelayKey key, Mark at) {
        heard = new Heard(key, at);
    }

    /** Counts a try at starting a room left over from an earlier run. */
    synchronized void countRecovery() {
        recoveries++;
    }

    /** Gives back a try that was none: nothing was queued, or the reload had to wait. */
    synchronized void giveBackRecovery() {
        recoveries--;
    }

    /** Whether the room has reported that it plays what the check is of, since the check's load. */
    synchronized boolean heardSince(Check check) {
        return heard != null && heard.key().equals(check.key()) && heard.at().seq() > check.load().seq();
    }

    /** Changes the check, unless another has taken its place. */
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
        left = null;
        movesOut = 0;
        leftOver = false;
        // One whose load has not ended yet is this play's own: it is made due, or dropped, when the load ends.
        if (check != null && check.due() != null) {
            check = null;
        }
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

    /** The station the room was last given, or seen on, if it was one of this version's. */
    Optional<RelayStation> stationGivenFor(RelayKey key) {
        Given last = given;
        return last != null && last.key().equals(key) ? Optional.of(last.station()) : Optional.empty();
    }

    /** The room was given a relay address of the station. */
    void give(RelayKey key, RelayStation station) {
        given = new Given(key, station);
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

    /** A new load: what it is owed replaces what was. */
    synchronized void arm(Owed debt) {
        owed = debt;
    }

    /**
     * The load a debt was armed for certainly never reached the speaker, so no try is counted. A debt that was open
     * before stands as it was, with its age and tries. Where none was and the room is still without music of ours, the
     * new one stands, to be tried on the back-off; else nothing is owed. After silence nothing is put back.
     */
    synchronized void undelivered(RecoveryGate.Cause armed, Owed before, boolean missing, boolean silenced) {
        if (owed == null || !owed.cause().equals(armed)) {
            return;
        }
        if (silenced) {
            owed = null;
        } else if (!missing || before != null && before.key().equals(owed.key())) {
            owed = before;
        }
        if (missing) {
            loadFailed();
        }
    }

    /** The load the room is owed for was found to have left it without its music. */
    synchronized void loadFailed() {
        lostLoad = owed == null ? null : owed.cause();
    }

    boolean failedLoad(RecoveryGate.Cause cause) {
        return cause.equals(lostLoad);
    }

    /** Nothing is owed the room any more. */
    synchronized void paid() {
        owed = null;
    }

    /**
     * Takes on a debt. One already open for the same station stays, with its age and tries, unless the room has since
     * been told something ({@code told}: the number of the last play, pause or stop here), which ended it.
     */
    synchronized void owe(Owed debt, long told) {
        if (owed == null || !owed.key().equals(debt.key()) || told > owed.cause().since().seq()) {
            owed = debt;
        }
    }

    /** A direct read found the room without what it is owed: reports are waited for once, then the debt is over. */
    synchronized void foundGone() {
        Owed debt = owed;
        if (debt == null) {
            return;
        }
        Standing now = debt.standing();
        if (!now.doubted()) {
            owed = debt.standing(new Standing(now.group(), now.known(), Deadline.after(ticker, GRACE), true,
                now.away()));
        } else if (!now.waiting()) {
            owed = null;
        }
    }

    synchronized boolean busy() {
        return running || inFlight != null && !inFlight.hasPassed();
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

    /** The queued reload has begun to run. */
    synchronized void runStarted() {
        running = true;
    }

    synchronized void release() {
        running = false;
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

    /**
     * A move of the room to the relay may have interrupted it: after the second the room is left off the relay until
     * it is played again. A way back is never refused by this.
     *
     * @return true if that was the second
     */
    synchronized boolean movedOut() {
        movesOut++;
        return movesOut == MOVES_MOST;
    }

    /** Whether the room has been moved as often as one play allows. */
    synchronized boolean capped() {
        return movesOut >= MOVES_MOST;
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
