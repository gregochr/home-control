package org.gregochr.home.sonos.command;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Observation;

/**
 * Whether what a speaker reports may be from before our last load or Play (version 3, section 3's last item). A report
 * has no time of its own, but it names its address: that decides first, and time only where it can't. Reports only: a
 * read is never old news.
 *
 * @param load the address of our last load or Play, or null if none with an address we know
 * @param sent when it was sent
 * @param wasPlaying whether the room already played that very address then
 * @param former the addresses the room held before it, none of them seen again by a read, each with what is known of
 *     the load that replaced it
 * @param doubted a report that waits for a read to say whether it is so, or null
 * @param held whether the room already held the load's address when it was sent, or what it held is not known
 * @param paused when a pause of ours last ran, with no load or Play of ours since
 * @param moved if the room is known to have moved at a former address, or before it was replaced, a moment that it
 *     was moving no earlier than; else NEVER
 * @param looks what the reads found, in the one order of what is learned
 * @param named the addresses our loads and Plays named, and which of them a read has since found it not playing on
 */
record News(String load, long sent, boolean wasPlaying, Map<String, Replaced> former, Report doubted, boolean held,
        long paused, long moved, Looks looks, Named named) {

    /**
     * The load that replaced an address.
     *
     * @param at what a pause there is older than: the send of the load, or the press that made it
     * @param since when a load of ours put the room there, having found it elsewhere, so that any movement there is
     *     later; else NEVER
     */
    record Replaced(long at, long since) {
    }

    /**
     * @param unpaused the place of the last read that found the room not paused, or NEVER
     * @param pausedAfter the place of such a read after which a later one found it paused, or NEVER
     */
    record Looks(long unpaused, long pausedAfter) {

        static Looks none() {
            return new Looks(RoomFacts.NEVER, RoomFacts.NEVER);
        }

        Looks found(Doing doing, long place) {
            if (doing != Doing.PAUSED) {
                return new Looks(Math.max(unpaused, place), pausedAfter);
            }
            return unpaused != RoomFacts.NEVER && place - unpaused > 0 ? new Looks(unpaused, unpaused) : this;
        }
    }

    /**
     * The addresses our loads and Plays named. A read that finds the room at another, or not playing there, while a
     * call of ours to a different address may still land, leaves a PLAYING told after it for another read to say: it
     * may have been sent before that call landed (section 24). With no such call it is newer news, and counts.
     *
     * @param addresses every one of them
     * @param denied those a read did not find it playing on, none sent and none found playing since, each with when
     *     the last call that made it so can land no more
     * @param read when that read began
     */
    record Named(Set<String> addresses, Map<String, Long> denied, long read) {

        Named {
            addresses = Set.copyOf(addresses);
            denied = Map.copyOf(denied);
        }

        static Named none() {
            return new Named(Set.of(), Map.of(), RoomFacts.NEVER);
        }

        Named sent(String address) {
            Set<String> all = new HashSet<>(addresses);
            all.add(address);
            Map<String, Long> left = new HashMap<>(denied);
            left.remove(address);
            return new Named(all, left, read);
        }

        /** A read begun at {@code at}, while calls to the addresses in {@code open} may still land, each until then. */
        Named readAt(String address, Doing doing, long at, Map<String, Long> open) {
            Map<String, Long> next = new HashMap<>(denied);
            for (String one : addresses) {
                open.forEach((call, until) -> {
                    if (!call.equals(one)) {
                        next.merge(one, until, (a, b) -> a - b > 0 ? a : b);
                    }
                });
            }
            if (doing == Doing.PLAYING || doing == Doing.TRANSITIONING) {
                next.remove(address);
            }
            return new Named(addresses, next, at);
        }

        /**
         * Whether the last read speaks against this report, which may be older than it. A denial ends with its call
         * (section 26.2): after that the report is newer news.
         */
        boolean denies(Observation seen, long subscribed, long now) {
            Long until = denied.get(seen.address());
            return seen.doing() == Doing.PLAYING && seen.named() && until != null && now - until < 0
                && !(subscribed != RoomFacts.NEVER && subscribed - read > 0);
        }
    }

    /** A report held back: what it said, what the relay had seen then, and when it was stamped. */
    record Report(Observation seen, Evidence heard, long at, long subscribed) {
    }

    /**
     * What a report is worth: it counts at once, it is about older music, one read is to say, or one read is to say
     * and until then it shows no movement either.
     */
    enum Word { COUNTS, OLD, DOUBTED, DENIED }

    News {
        former = Map.copyOf(former);
    }

    static News none() {
        return new News(null, RoomFacts.NEVER, false, Map.of(), null, false, RoomFacts.NEVER, RoomFacts.NEVER,
            Looks.none(), Named.none());
    }

    /**
     * A load or Play went out for {@code address}, the room then holding {@code held}; {@code replaced} is what the
     * sender says it replaces. Either may be null. {@code seenMoving} is when the room was last seen moving, or NEVER
     * where nothing has been seen since a spell or a pause of ours; {@code pressed} is when the press that made the
     * load was pressed, or NEVER where none did.
     */
    News sent(String address, String replaced, String had, boolean playing, long at, long seenMoving, long pressed) {
        Map<String, Replaced> before = new HashMap<>(former);
        long then = pressed == RoomFacts.NEVER ? at : pressed;
        for (String one : new String[] {replaced, had}) {
            if (one != null) {
                before.putIfAbsent(one, new Replaced(then, !this.held && one.equals(load) ? sent : RoomFacts.NEVER));
            }
        }
        before.remove(address);
        return new News(address, at, playing, before, doubted, had == null || had.equals(address), RoomFacts.NEVER,
            former.isEmpty() ? seenMoving : moved, looks, named.sent(address));
    }

    /** A pause of ours ran: what says it plays may be from before it, and movement before it counts no more. */
    News pausedByUs(long at) {
        return new News(load, sent, wasPlaying, former, doubted, held, at, RoomFacts.NEVER, looks, named);
    }

    /** The room went out of reach: movement before that counts no more. */
    News unmoved() {
        return new News(load, sent, wasPlaying, former, doubted, held, paused, RoomFacts.NEVER, looks,
            named);
    }

    /**
     * A report that shows the room moving, which may be of a former address or before our load: it moved after
     * {@code since} (the last spell, the load that put it there, or NEVER), when that is after what was known; when
     * else it was sent can't be known.
     */
    News movedBefore(long since) {
        long from = since + 1;
        return new News(load, sent, wasPlaying, former, doubted, held, paused,
            moved != RoomFacts.NEVER && moved - from >= 0 ? moved : from, looks, named);
    }

    /**
     * A read begun at {@code at} found the room doing this at {@code address}: {@code place} is its own in the order
     * of what is learned.
     */
    News looked(String address, Doing doing, long place, long at, Map<String, Long> open) {
        return new News(load, sent, wasPlaying, former, doubted, held, paused, moved, looks.found(doing, place),
            named.readAt(address, doing, at, open));
    }

    /** Our play ran: no pause of ours stands any more. */
    News playedByUs() {
        return new News(load, sent, wasPlaying, former, doubted, held, RoomFacts.NEVER, moved, looks, named);
    }

    Word of(Observation seen, boolean sounds, long subscribed, long now) {
        Word byLoad = byLoad(seen, sounds, subscribed, now);
        if (byLoad == Word.COUNTS && !sounds && named.denies(seen, subscribed, now)) {
            return Word.DENIED;
        }
        return byLoad == Word.COUNTS && beforeOurPause(seen.doing(), subscribed, now) ? Word.DOUBTED : byLoad;
    }

    /** Whether a report that the room moves may be from before the pause we ran a moment ago. */
    boolean beforeOurPause(Doing doing, long subscribed, long now) {
        boolean moving = doing == Doing.PLAYING || doing == Doing.TRANSITIONING;
        return moving && paused != RoomFacts.NEVER && now - paused <= RoomFacts.QUICK
            && !(subscribed != RoomFacts.NEVER && subscribed - paused > 0);
    }

    private Word byLoad(Observation seen, boolean sounds, long subscribed, long now) {
        if (load == null || madeSince(subscribed)) {
            return Word.COUNTS;
        }
        boolean soon = now - sent <= RoomFacts.QUICK;
        if (!seen.named()) {
            return soon ? Word.DOUBTED : Word.COUNTS;
        }
        if (!load.equals(seen.address())) {
            return former.containsKey(seen.address()) ? Word.OLD : Word.COUNTS;
        }
        // With sound on the relay, somebody connected since and was sent audio: it is not the music of before.
        boolean fits = seen.doing() == Doing.TRANSITIONING
            || seen.doing() == Doing.PLAYING && (!wasPlaying || sounds);
        return fits || !soon ? Word.COUNTS : Word.DOUBTED;
    }

    /** A subscription made after the load can't tell of anything older. */
    private boolean madeSince(long subscribed) {
        return subscribed != RoomFacts.NEVER && subscribed - sent > 0;
    }

    /**
     * A report counted. One that names the load's address, where the room didn't hold it at the send, was sent after
     * the load, and so was every later one of that subscription: nothing is doubted or dropped from then on.
     */
    News counted(Observation seen) {
        return !held && seen.named() && seen.address().equals(load) ? none().pausedByUs(paused).keeping(named) : this;
    }

    private News keeping(Named ours) {
        return new News(load, sent, wasPlaying, former, doubted, held, paused, moved, looks, ours);
    }

    /** Holds a report back; the same state told again keeps the time it was first told. */
    News doubting(Report report) {
        boolean again = doubted != null && doubted.seen().doing() == report.seen().doing()
            && doubted.seen().address().equals(report.seen().address());
        return new News(load, sent, wasPlaying, former, again ? doubted : report, held, paused, moved, looks, named);
    }

    /** Whether a PLAYING at {@code address} is held because a read spoke against it (section 24.1). */
    boolean holdsPlaying(String address) {
        return doubted != null && doubted.seen().address().equals(address)
            && named.denies(doubted.seen(), doubted.subscribed(), doubted.at());
    }

    /** Nothing waits for a read any more. */
    News settled() {
        return doubted == null ? this
            : new News(load, sent, wasPlaying, former, null, held, paused, moved, looks, named);
    }

    /** A read found the room at this address: what it reports of it from now is about now. */
    News found(String address) {
        if (!former.containsKey(address)) {
            return this;
        }
        Map<String, Replaced> before = new HashMap<>(former);
        before.remove(address);
        return new News(load, sent, wasPlaying, before, doubted, held, paused, moved, looks, named);
    }
}
