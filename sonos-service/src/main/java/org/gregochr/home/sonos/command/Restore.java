package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Whether a room's music comes back (docs/STEP-11.md 3.5): a pure function of what is known of the room
 * ({@link RoomFacts}), what its speaker says now and what the relay has seen of its listeners. The shell around it
 * finds the leader, takes its lock, reads, asks, applies the answer and sends, and asks again with everything fresh
 * right before the send. Nothing outside it decides whether music comes back. No I/O, no locks, no clock, no logger
 * and no state; every input has exactly one answer.
 *
 * <p>What the shell around it owes the memory ({@link Memory}), which no code here can see to:
 * <ul>
 * <li>a read is told ({@code Read}) before it is asked with;</li>
 * <li>{@code Restoring} is told only after the second asking answers that the room is to be sent to;</li>
 * <li>{@code Left} is told with the time the read began, so that a press made since is the later;</li>
 * <li>after a send that failed, the room is left for the sender's own back-off before it is asked again;</li>
 * <li>every address is told in its one normal form (RelayUris.normal);</li>
 * <li>evidence is counted from the {@code from} the debt has at the time, and says so;</li>
 * <li>each load is answered once, and a press's run is told only if it reached the speaker;</li>
 * <li>a debt let go of as {@code CHOSEN_ELSE} is handed to an heir whom a group change turns up within 10 s.</li>
 * </ul>
 *
 * <p>Two things the words of 3.5 allow for have no code here, as they can never be true of a debt still open: a debt
 * whose music has been heard is paid at once, so no open debt is one that "has been heard", and an out of reach room
 * has no "sound since" to make a later stop a person's.
 */
final class Restore {

    /** How long a debt lasts from when it is made. */
    static final long OWED_FOR = Duration.ofMinutes(10).toNanos();
    /** The most tries at starting a room again. */
    static final int TRIES = 5;
    /** How long a press for music, a group change and a followed speaker are given. */
    static final long SETTLE = Duration.ofSeconds(10).toNanos();
    /** How long a command still to run is waited for before asking again. */
    static final long COMMAND = Duration.ofSeconds(1).toNanos();
    /** How long a suspended debt sleeps before asking again. */
    static final long SUSPENDED = Duration.ofSeconds(5).toNanos();
    /** How long a room that plays the address a load was to replace is left asleep. */
    static final long ASLEEP = Duration.ofSeconds(60).toNanos();
    /** How long a direct load that was answered and is still opening is given at least. */
    static final long OPENING = Duration.ofSeconds(30).toNanos();

    private static final List<Duration> WAITS = List.of(Duration.ofSeconds(10), Duration.ofSeconds(20),
        Duration.ofSeconds(40), Duration.ofSeconds(80), Duration.ofSeconds(160), Duration.ofSeconds(200));
    private static final List<Duration> SILENT_WAITS = List.of(Duration.ofSeconds(5), Duration.ofSeconds(10),
        Duration.ofSeconds(20), Duration.ofSeconds(40), Duration.ofSeconds(60));

    private Restore() {
    }

    /** Why a room is owed. */
    enum Cause { LOADED, PRESSED, STATION_FAILED, LISTENER_LOST, OUT_OF_REACH, LEFT_OVER, HANDED_BACK }

    /** Which of its two addresses a debt's room was loaded with, or holds. */
    enum Loaded { RELAY, DIRECT }

    /** Whether the load had an answer, or timed out or was reset. */
    enum Delivery { ANSWERED, UNSURE }

    /** What a speaker says it does. */
    enum Doing { PLAYING, TRANSITIONING, PAUSED, STOPPED }

    /** How the last connection of the room's listeners ended. */
    enum Ended { BY_SPEAKER, STUCK, STATION, NONE }

    /** What the address a speaker shows is to the debt. */
    enum Shown { UNREADABLE, OWED_RELAY, OWN_DIRECT, FOLLOWS, EMPTY, REPLACED, OTHER }

    /**
     * Music a room is owed.
     *
     * @param number the debt's own number
     * @param load the number of its last load, 0 if it has none
     * @param key the favourite and its version
     * @param cause why
     * @param madeAt when the debt was made, as a ticker reading
     * @param from the one moment every "since" counts from
     * @param due when the present wait is over
     * @param tried when each restore since {@code madeAt} was sent
     * @param loaded the address it was loaded with, or holds
     * @param delivery how that load was answered
     * @param by who sent the load: a press, a move, or for a cause without a load of ours, null
     * @param pressAt when the press that made it was pressed, or NEVER
     * @param replacedPlaying whether the room played what the load replaced
     * @param address the address loaded, or held
     * @param replaced the address the load replaced, or null if not known
     * @param restored whether a restore of this debt has been answered: its cause then excuses no stop
     */
    record Owed(long number, long load, String key, Cause cause, long madeAt, long from, long due, List<Long> tried,
                Loaded loaded, Delivery delivery, RoomEvent.By by, long pressAt, boolean replacedPlaying,
                String address, String replaced, boolean restored) {

        /** Whether it was a move of a room heard playing. */
        boolean movedSounding() {
            return by == RoomEvent.By.MOVE && replacedPlaying;
        }

        /** This debt with another cause, counted from another moment: an event of its own, not yet restored. */
        Owed because(Cause why, long since, long next) {
            return new Owed(number, load, key, why, madeAt, since, next, tried, loaded, delivery, by, pressAt,
                replacedPlaying, address, replaced, false);
        }

        /** This debt once its own load has landed late: whole, but counted from then, and answered. */
        Owed landed(long when) {
            return new Owed(number, load, key, cause, madeAt, when, due, tried, loaded, Delivery.ANSWERED, by,
                pressAt, replacedPlaying, address, replaced, restored);
        }

        /** This debt with its load's answer. */
        Owed answered(Delivery how) {
            return new Owed(number, load, key, cause, madeAt, from, due, tried, loaded, how, by, pressAt,
                replacedPlaying, address, replaced, restored);
        }

        /** This debt, its restore answered. */
        Owed restoreAnswered() {
            return new Owed(number, load, key, cause, madeAt, from, due, tried, loaded, delivery, by, pressAt,
                replacedPlaying, address, replaced, true);
        }

        /** This debt due at another moment. */
        Owed dueAt(long next) {
            return new Owed(number, load, key, cause, madeAt, from, next, tried, loaded, delivery, by, pressAt,
                replacedPlaying, address, replaced, restored);
        }

        /**
         * This debt with an age of its own, its tries the restores sent since: none at a press, and never none because
         * a loss was told late.
         */
        Owed aged(long made) {
            List<Long> since = new ArrayList<>(tried);
            since.removeIf(sent -> sent - made < 0);
            return new Owed(number, load, key, cause, made, from, due, List.copyOf(since), loaded, delivery, by,
                pressAt, replacedPlaying, address, replaced, restored);
        }

        /** This debt with the age and the restores handed over with it. */
        Owed handed(long made, List<Long> restores) {
            return new Owed(number, load, key, cause, made, from, due, restores, loaded, delivery, by, pressAt,
                replacedPlaying, address, replaced, restored);
        }

        /** The restores made. */
        int tries() {
            return tried.size();
        }
    }

    /**
     * A read of a speaker.
     *
     * @param address what it holds, or null if nothing answered or the field was not there
     * @param relayed whether that is the debt's relay address
     * @param direct whether that is the station's own address
     * @param anyRelay whether it is a relay address of ours, whichever station's
     * @param doing its transport state
     * @param named whether this look names the address itself, or it is the one last known
     */
    record Observation(String address, boolean relayed, boolean direct, boolean anyRelay, Doing doing,
            boolean named) {

        /** A look that names its address, as every read and every report seen so far does. */
        Observation(String address, boolean relayed, boolean direct, boolean anyRelay, Doing doing) {
            this(address, relayed, direct, anyRelay, doing, true);
        }

        /** A read that failed. */
        static Observation none() {
            return new Observation(null, false, false, false, Doing.STOPPED);
        }
    }

    /**
     * What the relay has seen of listeners that may be the room's, since the debt's {@code from}.
     *
     * @param from the moment it was counted from: counted from another, it is no evidence
     * @param joined whether one has connected since
     * @param joinedSent whether audio has gone since to one that connected since
     * @param sent whether audio has gone since to any
     * @param connected whether one is connected now
     * @param connectedSent whether audio has gone since to one connected now
     * @param stationFresh whether the station's audio has been fresh and sent on since
     * @param ending how the last connection ended
     */
    record Evidence(long from, boolean joined, boolean joinedSent, boolean sent, boolean connected,
                    boolean connectedSent, boolean stationFresh, Ended ending) {

        static Evidence none() {
            return new Evidence(RoomFacts.NEVER, false, false, false, false, false, false, Ended.NONE);
        }
    }

    /** The evidence, if it was counted from this debt's {@code from}; else none. */
    static Evidence counted(Owed owed, Evidence heard) {
        return heard.from() == owed.from() ? heard : Evidence.none();
    }

    /** Why a debt ends. */
    enum Why {
        NOTHING_OWED, EXPIRED, SILENCED, HANDED_ON, UNREACHABLE, CHOSEN_ELSE, PAUSED, STOPPED_BY_PERSON, PAID,
        GAVE_UP;

        /** Whether ending so also writes a silence down. */
        boolean silences() {
            return this == PAUSED || this == STOPPED_BY_PERSON;
        }

        /** Whether the room is then left alone until someone wants something of it. */
        boolean resigns() {
            return this == EXPIRED || this == GAVE_UP;
        }
    }

    /** The one answer. */
    sealed interface Decision {
    }

    /** Load the station's own address with Play. */
    record Send() implements Decision {
    }

    /** Nothing is sent and no try counted; ask again at {@code until} at the latest. */
    record Wait(long until) implements Decision {
    }

    /** The debt ends. */
    record Leave(Why why) implements Decision {
    }

    /** How long the load made by the restore numbered {@code tries} is given; a first load is numbered 0. */
    static Duration waitAfter(int tries) {
        return WAITS.get(Math.min(tries, TRIES));
    }

    /** How long to leave a speaker that has not answered {@code missed} times running. */
    static Duration silentWait(int missed) {
        return SILENT_WAITS.get(Math.min(Math.max(missed, 1), SILENT_WAITS.size()) - 1);
    }

    /** What the address is to the debt, in the order of the list. */
    static Shown shown(Observation seen, Owed owed) {
        String address = seen.address();
        if (address == null) {
            return Shown.UNREADABLE;
        }
        if (seen.relayed()) {
            return Shown.OWED_RELAY;
        }
        if (seen.direct()) {
            return Shown.OWN_DIRECT;
        }
        // What the debt's own address is, though it is another station's: a late load landed there.
        if (address.equals(owed.address())) {
            return owed.loaded() == Loaded.RELAY ? Shown.OWED_RELAY : Shown.OWN_DIRECT;
        }
        if (address.startsWith("x-rincon:")) {
            return Shown.FOLLOWS;
        }
        if (address.isEmpty()) {
            return Shown.EMPTY;
        }
        return address.equals(owed.replaced()) ? Shown.REPLACED : Shown.OTHER;
    }

    /**
     * Whether the speaker shows what our last load was to replace, that load without an answer: then it is as before
     * the load. Never the relay's address. Where what was replaced is not known, anything else counts.
     */
    static boolean wasThere(Observation seen, Owed owed) {
        // Never the address that was loaded, whatever it replaced.
        if (owed.delivery() != Delivery.UNSURE || seen.address() == null || seen.relayed()
                || seen.address().equals(owed.address())) {
            return false;
        }
        return owed.replaced() == null ? shown(seen, owed) == Shown.OTHER : seen.address().equals(owed.replaced());
    }

    /**
     * Whether the room sounds: the music is heard there (the words of 3.5). Off the relay's address that is the
     * station's own: what else a room plays does not pay, so that a room left as it was is seen to be.
     */
    static boolean sound(Owed owed, Observation seen, Evidence heard, long now) {
        if (seen.doing() != Doing.PLAYING) {
            return false;
        }
        // The station's own address is sound for every cause.
        if (seen.direct()) {
            return true;
        }
        if (!seen.relayed()) {
            return false;
        }
        Evidence since = counted(owed, heard);
        return switch (owed.cause()) {
            case LEFT_OVER, HANDED_BACK -> false;
            case STATION_FAILED -> since.stationFresh();
            case LOADED, PRESSED, LISTENER_LOST, OUT_OF_REACH -> soundOnRelay(owed, since, now);
        };
    }

    /** On the relay's address, what each cause takes for the room's own listener. */
    private static boolean soundOnRelay(Owed owed, Evidence heard, long now) {
        if (owed.cause() == Cause.LISTENER_LOST) {
            return heard.connectedSent();
        }
        if (owed.cause() == Cause.OUT_OF_REACH) {
            return heard.sent();
        }
        return heard.joinedSent() || now - owed.due() >= 0 && heard.connectedSent();
    }

    /** When the wait really ends: a listener, or a slow station, is given longer. */
    static long due(Owed owed, Observation seen, Evidence heard) {
        boolean first = owed.cause() == Cause.LOADED || owed.cause() == Cause.PRESSED;
        long due = owed.due();
        if (first && owed.loaded() == Loaded.RELAY && counted(owed, heard).joined()) {
            due = later(due, owed.from() + SETTLE);
        }
        if (owed.loaded() == Loaded.DIRECT && owed.delivery() == Delivery.ANSWERED
                && seen.doing() == Doing.TRANSITIONING) {
            due = later(due, owed.from() + OPENING);
        }
        return due;
    }

    private static long later(long one, long other) {
        return one - other >= 0 ? one : other;
    }

    /**
     * Decides, by the first row that fits.
     *
     * @param facts what is known of the room
     * @param seen what the speaker says, fresh
     * @param heard what the relay has seen of its listeners
     * @param now the ticker reading
     * @param heirKnown where another room leads this music, whether it is known which
     * @return the answer
     */
    static Decision decide(RoomFacts facts, Observation seen, Evidence heard, long now, boolean heirKnown) {
        Owed owed = facts.owed();
        if (owed == null) {
            return new Leave(Why.NOTHING_OWED);
        }
        Evidence since = counted(owed, heard);
        if (now - owed.madeAt() >= OWED_FOR) {
            return new Leave(Why.EXPIRED);
        }
        Decision answer = beforeTheRead(facts, now, heirKnown);
        if (answer == null) {
            answer = byTheRead(facts, owed, seen, since, now);
        }
        // No wait goes past the debt's own end.
        return answer instanceof Wait wait && wait.until() - (owed.madeAt() + OWED_FOR) > 0
            ? new Wait(owed.madeAt() + OWED_FOR) : answer;
    }

    /** Rows 3 to 9: what is wanted, and whose the music is; null if none of them fits. */
    private static Decision beforeTheRead(RoomFacts facts, long now, boolean heirKnown) {
        if (facts.commandWaiting() || facts.beingJudged() && !facts.closing()) {
            return new Wait(now + COMMAND);
        }
        Decision silent = silenced(facts, now);
        if (silent != null) {
            return silent;
        }
        if (!facts.leads()) {
            return another(facts, now, heirKnown);
        }
        return facts.closing() ? null : settling(facts, now);
    }

    /**
     * Row 7: another room leads this music, and a debt is never handed to nobody. At shutdown, with no heir known, the
     * later rows answer, by what the speaker says.
     */
    private static Decision another(RoomFacts facts, long now, boolean heirKnown) {
        if (heirKnown) {
            return new Leave(Why.HANDED_ON);
        }
        return facts.closing() ? null : new Wait(now + COMMAND);
    }

    /** Rows 4 to 6: silence is wanted. */
    private static Decision silenced(RoomFacts facts, long now) {
        if (facts.last() != RoomFacts.Last.SILENCE) {
            return null;
        }
        if (facts.reached()) {
            return facts.quickStop() ? null : new Leave(Why.SILENCED);
        }
        return facts.wordSinceSilence() || facts.closing() ? new Leave(Why.SILENCED) : new Wait(now + SUSPENDED);
    }

    /** Rows 8 and 9: a group just changed, and music just asked for with nothing loaded, are given their time. */
    private static Decision settling(RoomFacts facts, long now) {
        if (facts.regroupedAt() != RoomFacts.NEVER && now - facts.regroupedAt() < SETTLE) {
            return new Wait(facts.regroupedAt() + SETTLE);
        }
        return facts.asked() && now - facts.pressedAt() < SETTLE ? new Wait(facts.pressedAt() + SETTLE) : null;
    }

    /** Rows 10 to 14: what the address alone says. */
    private static Decision byTheRead(RoomFacts facts, Owed owed, Observation seen, Evidence heard, long now) {
        return switch (shown(seen, owed)) {
            case UNREADABLE -> facts.closing() ? new Leave(Why.UNREACHABLE)
                : new Wait(now + silentWait(facts.missed()).toNanos());
            case FOLLOWS -> following(facts, now);
            case EMPTY -> mayBeEmpty(facts, owed, seen) ? theLoad(facts, owed, seen, heard, now)
                : new Leave(Why.CHOSEN_ELSE);
            case OWED_RELAY, OWN_DIRECT, REPLACED, OTHER -> holding(facts, owed, seen, heard, now);
        };
    }

    private static Decision following(RoomFacts facts, long now) {
        long since = facts.followsSince() == RoomFacts.NEVER ? now : facts.followsSince();
        return facts.closing() || now - since >= SETTLE ? new Leave(Why.CHOSEN_ELSE) : new Wait(since + SETTLE);
    }

    /** Rows 12 and 13: a speaker back from a spell with nothing, or left as it was before an unsure load. */
    private static boolean mayBeEmpty(RoomFacts facts, Owed owed, Observation seen) {
        // Nothing is sent over a speaker that says it plays, even one that holds nothing.
        return seen.doing() != Doing.PLAYING
            && (owed.cause() == Cause.OUT_OF_REACH && !facts.playedElsewhere() || wasThere(seen, owed));
    }

    /** Rows 15 to 18. */
    private static Decision holding(RoomFacts facts, Owed owed, Observation seen, Evidence heard, long now) {
        if (wasThere(seen, owed)) {
            return wasThereRows(facts, owed, seen, heard, now);
        }
        Shown shown = shown(seen, owed);
        boolean ours = shown == Shown.OWED_RELAY
            || shown == Shown.OWN_DIRECT && !(owed.loaded() == Loaded.RELAY && owed.delivery() == Delivery.ANSWERED);
        return ours ? holdingOurs(facts, owed, seen, heard, now) : new Leave(Why.CHOSEN_ELSE);
    }

    /** Rows 15 to 17: the speaker is as it was before a load that had no answer. */
    private static Decision wasThereRows(RoomFacts facts, Owed owed, Observation seen, Evidence heard, long now) {
        if (seen.doing() == Doing.PLAYING || seen.doing() == Doing.TRANSITIONING) {
            // On a relay address of ours that no connected listener of the room gets audio from, nobody hears it.
            if (seen.anyRelay() && !heard.connectedSent()) {
                return theLoad(facts, owed, seen, heard, now);
            }
            return facts.closing() ? new Leave(Why.CHOSEN_ELSE) : new Wait(now + ASLEEP);
        }
        if (quietByAPerson(facts, owed)) {
            return new Leave(seen.doing() == Doing.PAUSED ? Why.PAUSED : Why.STOPPED_BY_PERSON);
        }
        return theLoad(facts, owed, seen, heard, now);
    }

    /** Row 16: whether a stop or pause of what was to be replaced is a person's. */
    private static boolean quietByAPerson(RoomFacts facts, Owed owed) {
        boolean playedThen = owed.replacedPlaying() || facts.playedThere();
        // Never while the speaker has been out of reach and nothing has had sound since, unless seen playing there.
        boolean told = owed.cause() != Cause.OUT_OF_REACH || facts.playedThere();
        // quickStop is a load's own: a debt out of reach is judged by its own row, until a restore of it is answered.
        boolean again = facts.quickStop() && (owed.cause() != Cause.OUT_OF_REACH || owed.restored());
        // Section 20 (ii), a trial: the fold took this stop for the old music failing to open.
        // Marked by an odd reading, which no story's clock gives: only openingFailed sets it.
        boolean failed = (facts.dropoutStop() & 1) != 0 && facts.spellAt() != RoomFacts.NEVER
            && facts.dropoutStop() - facts.spellAt() > 0 && facts.dropoutStop() != RoomFacts.NEVER;
        return playedThen && told && !facts.otherPressSinceMoving(owed) && !again && !failed;
    }

    /** Rows 19 and 20: the speaker holds one of our two addresses. What a stop was, the facts have said already. */
    private static Decision holdingOurs(RoomFacts facts, Owed owed, Observation seen, Evidence heard, long now) {
        if (seen.doing() == Doing.PLAYING && (seen.direct()
                || !facts.closing() && sound(owed, seen, heard, now))) {
            return new Leave(Why.PAID);
        }
        if (seen.doing() == Doing.PAUSED && !facts.pausedBeforePress() && !facts.unseenSinceSpell()) {
            return new Leave(Why.PAUSED);
        }
        return theLoad(facts, owed, seen, heard, now);
    }

    /** Rows 22 to 24: the wait, the limit and the load. */
    private static Decision theLoad(RoomFacts facts, Owed owed, Observation seen, Evidence heard, long now) {
        long due = due(owed, seen, heard);
        if (!facts.closing() && now - due < 0) {
            return new Wait(due);
        }
        if (!facts.closing() && owed.tries() >= TRIES) {
            return new Leave(Why.GAVE_UP);
        }
        return new Send();
    }
}
