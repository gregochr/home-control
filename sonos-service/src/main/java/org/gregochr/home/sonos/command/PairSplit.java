package org.gregochr.home.sonos.command;

import java.util.Map;

import org.gregochr.home.sonos.command.Restore.Doing;

/**
 * Version 3, section 21, rule 1: a pair that splits. The topology doesn't say who left, but the room that followed
 * does. Where the first read of it since finds it opening or playing at the address the group held, the leader left:
 * the debt goes with the music, and the leader's STOPPED is its own. No restore goes to the leader meanwhile: every
 * room whose group just changed is given 10 s (row 8), which is as long as the question stays open.
 */
final class PairSplit {

    private PairSplit() {
    }

    /**
     * The room as this is to be told to it: where this is the read the split asked for and shows that the leader left,
     * with the leader's debt and intents, which the leader then has no more.
     */
    static RoomFacts taking(Map<String, RoomFacts> rooms, RoomFacts was, Told told) {
        RoomFacts.Split split = was.split();
        if (split == null || split.keeps() || !split.open(told.at().at()) || !(told.what() instanceof
            RoomEvent.Seen seen)
                || seen.from() != RoomEvent.From.READ || !goesOn(seen.seen(), split.address())) {
            return was;
        }
        RoomFacts former = rooms.get(split.other());
        rooms.put(split.other(), former.handedOn(told.at()));
        return was.inheriting(former, told.at());
    }

    private static boolean goesOn(Restore.Observation seen, String group) {
        return (seen.doing() == Doing.PLAYING || seen.doing() == Doing.TRANSITIONING) && seen.address().equals(group);
    }

    /** Ends a question this has answered, or made idle, and asks one where this split a pair. */
    static void after(Map<String, RoomFacts> rooms, RoomFacts was, Told told) {
        if (was.split() != null && (!was.split().open(told.at().at()) || ends(was.split(), told.what()))) {
            forget(rooms, told.room(), told.at());
            forget(rooms, was.split().other(), told.at());
        }
        if (was.follows() != null && told.what() instanceof RoomEvent.Regrouped group && group.leads()) {
            ask(rooms, was.follows(), told);
        }
    }

    /**
     * The first of these closes it: the follower's answered read, or its being marked offline; either of the two in a
     * group again, or following. Closed without an answer, the debt stays where it was.
     */
    private static boolean ends(RoomFacts.Split split, RoomEvent what) {
        return switch (what) {
            case RoomEvent.Seen seen -> !split.keeps() && seen.from() == RoomEvent.From.READ
                && seen.seen().address() != null;
            case RoomEvent.Offline _ -> !split.keeps();
            case RoomEvent.Joined _ -> true;
            case RoomEvent.Regrouped group -> !group.leads();
            default -> false;
        };
    }

    private static void forget(Map<String, RoomFacts> rooms, String room, Mark at) {
        rooms.computeIfPresent(room, (name, facts) -> facts.splitting(null, at));
    }

    private static void ask(Map<String, RoomFacts> rooms, String leader, Told told) {
        RoomFacts former = rooms.get(leader);
        if (former == null || !former.leads() || former.owed() == null
                || rooms.values().stream().anyMatch(facts -> leader.equals(facts.follows()))) {
            return;
        }
        rooms.put(told.room(), rooms.get(told.room()).splitting(
            new RoomFacts.Split(leader, former.address(), false, told.at().at()), told.at()));
        rooms.put(leader, former.splitting(new RoomFacts.Split(told.room(), former.address(), true, told.at().at()),
            told.at()));
    }
}
