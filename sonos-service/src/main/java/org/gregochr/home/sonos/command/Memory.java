package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The facts of the household's rooms as a fold over what was learned, in the order it happened and not the order it was
 * told (version 3, section 10). Beside the facts it keeps the events of the last while and the facts from before them:
 * an event told late goes to its place and the fold is run again from there; one told twice is nothing; one older than
 * 30 s is nothing, and counted. Pure, and a value: telling gives the next one.
 *
 * @param base the facts before the events kept
 * @param baseOrder the order of the newest event folded into them
 * @param recent the events kept, in order
 * @param facts the facts now
 * @param stale how many events came too late to be placed
 */
record Memory(Map<String, RoomFacts> base, long baseOrder, List<Told> recent, Map<String, RoomFacts> facts,
              long stale) {

    /** How old an event may be when it is told. */
    static final long LATE = Duration.ofSeconds(30).toNanos();
    /** How long events are kept: a press or a send must still be here when it is found to have done nothing. */
    static final long KEEP = Duration.ofSeconds(60).toNanos();

    private static final Comparator<Told> ORDER = Comparator.<Told>comparingLong(told -> told.at().seq())
        .thenComparing(told -> told.what().getClass().getName())
        .thenComparingLong(Told::number).thenComparing(Told::room);

    Memory {
        base = Map.copyOf(base);
        recent = List.copyOf(recent);
        facts = Map.copyOf(facts);
    }

    static Memory empty() {
        return new Memory(Map.of(), Long.MIN_VALUE, List.of(), Map.of(), 0);
    }

    /** What is known of a room. */
    RoomFacts of(String room) {
        return facts.getOrDefault(room, RoomFacts.fresh());
    }

    /**
     * The next memory.
     *
     * @param told what was learned
     * @param now the ticker reading as it is told
     * @return the memory then
     */
    Memory tell(Told told, long now) {
        if (now - told.at().at() > LATE || told.at().seq() < baseOrder) {
            return new Memory(base, baseOrder, recent, facts, stale + 1);
        }
        for (Told kept : recent) {
            if (same(kept, told)) {
                return this;
            }
        }
        List<Told> next = new ArrayList<>(recent);
        next.add(told);
        next.sort(ORDER);
        Map<String, RoomFacts> start = new HashMap<>(base);
        long order = baseOrder;
        Withdrawn withdrawn = withdrawn(next);
        while (!next.isEmpty() && now - next.getFirst().at().at() > KEEP) {
            Told oldest = next.removeFirst();
            apply(start, oldest, withdrawn);
            order = Math.max(order, oldest.at().seq());
        }
        Map<String, RoomFacts> current = new HashMap<>(start);
        next.forEach(event -> apply(current, event, withdrawn));
        return new Memory(start, order, next, current, stale);
    }

    /** A second telling of one event: the same kind, cause and number, for the same room. */
    private static boolean same(Told one, Told other) {
        return one.number() == other.number() && one.room().equals(other.room())
            && one.what().getClass() == other.what().getClass()
            && !(one.what() instanceof RoomEvent.Judged first && other.what() instanceof RoomEvent.Judged second
                && first.cause() != second.cause())
            // A read and a notify are numbered apart.
            && !(one.what() instanceof RoomEvent.Seen seen && other.what() instanceof RoomEvent.Seen again
                && seen.from() != again.from());
    }

    /**
     * What is as though it had never been. A play-or-pause that ran and did nothing: every other press counts whatever
     * came of it, so a pause that finds the room silent already is a pause. And a send that certainly never reached the
     * speaker, with the try it was: what else happened meanwhile stands by itself. A load whose address the speaker
     * refused stays a load, and only its having replaced something is as though it had never been (section 3).
     *
     * @param presses the numbers of those presses
     * @param sends the numbers of those sends
     * @param refused the numbers of the loads that replaced nothing
     */
    private record Withdrawn(Set<Long> presses, Set<Long> sends, Set<Long> refused) {

        RoomEvent asItWas(Told told) {
            return told.what() instanceof RoomEvent.LoadSent load && refused.contains(told.number())
                ? load.replacingNothing() : told.what();
        }

        boolean holds(Told told) {
            return switch (told.what()) {
                case RoomEvent.Press _ -> presses.contains(told.number());
                case RoomEvent.LoadSent _, RoomEvent.PlainPlay _, RoomEvent.OtherPlayed _ ->
                    sends.contains(told.number());
                default -> false;
            };
        }
    }

    private static Withdrawn withdrawn(List<Told> events) {
        Set<Long> nothing = new HashSet<>();
        Set<Long> toggles = new HashSet<>();
        events.forEach(told -> {
            if (told.what() instanceof RoomEvent.PressRan ran && ran.did() == RoomEvent.Did.NOTHING) {
                nothing.add(ran.press());
            }
            if (told.what() instanceof RoomEvent.Press press && press.playOrPause()) {
                toggles.add(told.number());
            }
        });
        nothing.retainAll(toggles);
        return new Withdrawn(nothing, answeredSoon(events, true), answeredSoon(events, false));
    }

    /**
     * The sends that certainly never arrived ({@code unsent}), or whose address was refused, where that is known soon
     * enough: later than this, one told late could find the send already folded away, and the facts would hang on the
     * order of telling.
     */
    private static Set<Long> answeredSoon(List<Told> events, boolean unsent) {
        Map<Long, Long> sent = new HashMap<>();
        events.forEach(told -> {
            if (told.what() instanceof RoomEvent.LoadSent || told.what() instanceof RoomEvent.PlainPlay
                    || told.what() instanceof RoomEvent.OtherPlayed) {
                sent.put(told.number(), told.at().at());
            }
        });
        Set<Long> found = new HashSet<>();
        events.forEach(told -> {
            if (told.what() instanceof RoomEvent.Answered answer
                    && (unsent ? answer.how() == null : answer.replacedNothing())
                    && sent.containsKey(answer.load()) && told.at().at() - sent.get(answer.load()) <= KEEP - LATE) {
                found.add(answer.load());
            }
        });
        return found;
    }

    private static void apply(Map<String, RoomFacts> rooms, Told told, Withdrawn withdrawn) {
        if (withdrawn.holds(told)) {
            return;
        }
        RoomFacts before = rooms.getOrDefault(told.room(), RoomFacts.fresh());
        RoomFacts was = PairSplit.taking(rooms, before, told);
        RoomFacts next = switch (told.what()) {
            case RoomEvent.Inherit from -> was.inheriting(rooms.getOrDefault(from.from(), RoomFacts.fresh()),
                told.at());
            case RoomEvent.Joined group -> was.joining(group.leader(),
                rooms.getOrDefault(group.leader(), RoomFacts.fresh()), told.at());
            default -> was.on(withdrawn.asItWas(told), told.at(), told.number());
        };
        rooms.put(told.room(), next);
        if (!next.wish().equals(was.wish())) {
            // Every press for the group, and every act seen at its leader, is written for all the rooms in it.
            rooms.replaceAll((room, facts) -> told.room().equals(facts.follows())
                ? facts.wishing(next.wish(), told.at()) : facts);
        }
        if (told.what() instanceof RoomEvent.Inherit from) {
            rooms.computeIfPresent(from.from(), (room, old) -> old.handedOn(told.at()));
        } else if (told.what() instanceof RoomEvent.Answered answer) {
            // Loads stay with the speaker they went to; the answer finds its debt wherever that is now.
            rooms.replaceAll((room, facts) -> !room.equals(told.room()) && facts.owes(answer.load())
                ? facts.answeredElsewhere(answer, told.at()) : facts);
        }
        PairSplit.after(rooms, before, told);
    }
}
