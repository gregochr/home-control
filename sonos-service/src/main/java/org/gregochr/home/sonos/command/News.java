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
 */
record News(String load, long sent, boolean wasPlaying, Set<String> former, Report doubted) {

    /** A report held back: what it said, what the relay had seen then, and when it was stamped. */
    record Report(Observation seen, Evidence heard, long at, boolean first) {
    }

    /** What a report is worth: it counts at once, it is about older music, or one read is to say. */
    enum Word { COUNTS, OLD, DOUBTED }

    News {
        former = Set.copyOf(former);
    }

    static News none() {
        return new News(null, RoomFacts.NEVER, false, Set.of(), null);
    }

    /**
     * A load or Play went out for {@code address}, the room then holding {@code held}; {@code replaced} is what the
     * sender says it replaces. Either may be null.
     */
    News sent(String address, String replaced, String held, boolean playing, long at) {
        Set<String> before = new HashSet<>(former);
        if (replaced != null) {
            before.add(replaced);
        }
        if (held != null) {
            before.add(held);
        }
        before.remove(address);
        return new News(address, at, playing, before, doubted);
    }

    Word of(Observation seen, long now) {
        if (load == null) {
            return Word.COUNTS;
        }
        boolean soon = now - sent <= RoomFacts.QUICK;
        if (!seen.named()) {
            return soon ? Word.DOUBTED : Word.COUNTS;
        }
        if (!load.equals(seen.address())) {
            return former.contains(seen.address()) ? Word.OLD : Word.COUNTS;
        }
        boolean fits = seen.doing() == Doing.TRANSITIONING || seen.doing() == Doing.PLAYING && !wasPlaying;
        return fits || !soon ? Word.COUNTS : Word.DOUBTED;
    }

    /** Holds a report back; the same state told again keeps the time it was first told. */
    News doubting(Report report) {
        boolean again = doubted != null && doubted.seen().doing() == report.seen().doing()
            && doubted.seen().address().equals(report.seen().address());
        return new News(load, sent, wasPlaying, former, again ? doubted : report);
    }

    /** Nothing waits for a read any more. */
    News settled() {
        return doubted == null ? this : new News(load, sent, wasPlaying, former, null);
    }

    /** A read found the room at this address: what it reports of it from now is about now. */
    News found(String address) {
        if (!former.contains(address)) {
            return this;
        }
        Set<String> before = new HashSet<>(former);
        before.remove(address);
        return new News(load, sent, wasPlaying, before, doubted);
    }
}
