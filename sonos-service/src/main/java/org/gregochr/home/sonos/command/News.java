package org.gregochr.home.sonos.command;

import java.util.HashSet;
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
 * @param former the addresses the room held before it, none of them seen again by a read
 * @param doubted a report that waits for a read to say whether it is so, or null
 * @param held whether the room already held the load's address when it was sent, or what it held is not known
 * @param paused when a pause of ours last ran, with no load or Play of ours since
 * @param replacedAt when the first load that replaced one of the former addresses was sent
 * @param moved if the room is known to have moved at a former address, or before it was replaced, a moment that it
 *     was moving no earlier than; else NEVER
 */
record News(String load, long sent, boolean wasPlaying, Set<String> former, Report doubted, boolean held,
        long paused, long replacedAt, long moved) {

    /** A report held back: what it said, what the relay had seen then, and when it was stamped. */
    record Report(Observation seen, Evidence heard, long at, long subscribed) {
    }

    /** What a report is worth: it counts at once, it is about older music, or one read is to say. */
    enum Word { COUNTS, OLD, DOUBTED }

    News {
        former = Set.copyOf(former);
    }

    static News none() {
        return new News(null, RoomFacts.NEVER, false, Set.of(), null, false, RoomFacts.NEVER,
            RoomFacts.NEVER, RoomFacts.NEVER);
    }

    /**
     * A load or Play went out for {@code address}, the room then holding {@code held}; {@code replaced} is what the
     * sender says it replaces. Either may be null. {@code seenMoving} is when the room was last seen moving, or NEVER
     * where nothing has been seen since a spell or a pause of ours.
     */
    News sent(String address, String replaced, String had, boolean playing, long at, long seenMoving) {
        Set<String> before = new HashSet<>(former);
        if (replaced != null) {
            before.add(replaced);
        }
        if (had != null) {
            before.add(had);
        }
        before.remove(address);
        boolean stillThere = !former.isEmpty();
        return new News(address, at, playing, before, doubted, had == null || had.equals(address), RoomFacts.NEVER,
            stillThere ? replacedAt : at, stillThere ? moved : seenMoving);
    }

    /** A pause of ours ran: what says it plays may be from before it, and movement before it counts no more. */
    News pausedByUs(long at) {
        return new News(load, sent, wasPlaying, former, doubted, held, at, replacedAt, RoomFacts.NEVER);
    }

    /** The room went out of reach: movement before that counts no more. */
    News unmoved() {
        return new News(load, sent, wasPlaying, former, doubted, held, paused, replacedAt, RoomFacts.NEVER);
    }

    /**
     * A report that the room moves at a former address: it moved, no earlier than {@code since}, when that is after
     * what was known; when it was sent otherwise can't be known.
     */
    News movedBefore(long since) {
        long from = since == RoomFacts.NEVER ? RoomFacts.NEVER + 1 : since;
        return new News(load, sent, wasPlaying, former, doubted, held, paused, replacedAt,
            moved != RoomFacts.NEVER && moved - from >= 0 ? moved : from);
    }

    /** Our play ran: no pause of ours stands any more. */
    News playedByUs() {
        return new News(load, sent, wasPlaying, former, doubted, held, RoomFacts.NEVER, replacedAt, moved);
    }

    Word of(Observation seen, boolean sounds, long subscribed, long now) {
        Word byLoad = byLoad(seen, sounds, subscribed, now);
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
            return former.contains(seen.address()) ? Word.OLD : Word.COUNTS;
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
        return !held && seen.named() && seen.address().equals(load) ? none().pausedByUs(paused) : this;
    }

    /** Holds a report back; the same state told again keeps the time it was first told. */
    News doubting(Report report) {
        boolean again = doubted != null && doubted.seen().doing() == report.seen().doing()
            && doubted.seen().address().equals(report.seen().address());
        return new News(load, sent, wasPlaying, former, again ? doubted : report, held, paused, replacedAt, moved);
    }

    /** Nothing waits for a read any more. */
    News settled() {
        return doubted == null ? this
            : new News(load, sent, wasPlaying, former, null, held, paused, replacedAt, moved);
    }

    /** A read found the room at this address: what it reports of it from now is about now. */
    News found(String address) {
        if (!former.contains(address)) {
            return this;
        }
        Set<String> before = new HashSet<>(former);
        before.remove(address);
        return new News(load, sent, wasPlaying, before, doubted, held, paused, replacedAt, moved);
    }
}
