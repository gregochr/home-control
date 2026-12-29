package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.evening.Evening.Address;

/** A thing done at the speaker, and from when the service could know of it. */
final class Act {

    final Diary.Kind kind;
    final long at;
    long knownAt;
    final Address address;
    final Doing doing;
    /** Why this stop, should it make a verdict, is one no service could be held to; or null. */
    String excuse;
    /** Learned from a read, which a report thrown away takes nothing from. */
    boolean byRead;
    /** Whether a restore has undone it, when it is no silence any more (section 11, check 2). */
    boolean undone;
    /** The copies heirs have of it: a report thrown away takes it back from them too. */
    final List<Act> copies = new ArrayList<>();

    Act(Diary.Kind kind, long at, long knownAt, Address address, Doing doing) {
        this.kind = kind;
        this.at = at;
        this.knownAt = knownAt;
        this.address = address;
        this.doing = doing;
    }

    /** A copy of its own: what an heir makes of it says nothing of the leaver's. */
    Act copy() {
        Act copy = new Act(kind, at, knownAt, address, doing);
        copy.excuse = excuse;
        copy.byRead = byRead;
        copy.undone = undone;
        copies.add(copy);
        return copy;
    }
}
