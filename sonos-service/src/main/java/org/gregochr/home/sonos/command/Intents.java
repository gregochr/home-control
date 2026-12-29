package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import org.gregochr.home.sonos.device.PlayerId;

/**
 * The one record of what is wanted of each room: silence or music, with the moment of the press, or of the report for
 * a stop or a start made in the Sonos app. Intents are compared only with each other, by that order, and the last one
 * decides (docs/STEP-11.md 3.5). Recovery loads, moves and retries are no intents.
 */
final class Intents {

    /** What an intent asks of a room. */
    enum Wants {
        /** A pause, or a stop seen in the app. */
        SILENCE,
        /** A play, a move on, something new to play, or a start seen in the app. */
        MUSIC
    }

    /**
     * An intent.
     *
     * @param wants silence or music
     * @param at when it was pressed or reported
     * @param app whether it was seen in the app, not pressed here
     * @param leader the coordinator of the room at the press
     * @param group the players it was for
     */
    record Intent(Wants wants, Mark at, boolean app, PlayerId leader, Set<PlayerId> group) {
    }

    /**
     * A room's record.
     *
     * @param last the last intent
     * @param play the last that asked for music, or null
     * @param seen whether that music has been seen playing
     * @param quiet the number of the last silence, or zero
     * @param sent the number of the moment the last intent's own call went out, or zero if none has
     * @param before the record as it was before the last press, or null: that press may yet be read otherwise
     */
    record Held(Intent last, Intent play, boolean seen, long quiet, long sent, Held before) {
        Held(Intent last, Intent play, boolean seen, long quiet, long sent) {
            this(last, play, seen, quiet, sent, null);
        }

        private Held over(Held earlier) {
            return new Held(last, play, seen, quiet, sent, earlier);
        }
    }

    /**
     * A coordinator's report of playing.
     *
     * @param at when it was reported
     * @param changed whether the speaker was last known stopped or paused
     * @param stirred the number of the first report of opening or playing since it was last stopped or paused
     * @param quietSeen the number of its last report of stopped or paused, or zero
     * @param pending whether a play, pause or stop of the group has still to run
     * @param ofLoad the number of our load this is the first playing of, or zero
     */
    record Playing(Mark at, boolean changed, long stirred, long quietSeen, boolean pending, long ofLoad) {
    }

    private final Map<PlayerId, Held> rooms = new LinkedHashMap<>();
    /** The number of the last silence of each room's that is known to have reached the speaker. */
    private final Map<PlayerId, Long> reached = new LinkedHashMap<>();

    /**
     * Writes a press down for every player of its group. One of the same moment replaces it: what was really sent
     * replaces what the press was taken for. An older one changes nothing.
     */
    synchronized void press(Intent intent) {
        intent.group().forEach(player -> rooms.merge(player, fresh(intent), (held, offered) -> add(held, intent)));
    }

    /** A press whose meaning depends on the record: read and written in one step. */
    synchronized void press(Supplier<Intent> intent) {
        press(intent.get());
    }

    private static Held fresh(Intent intent) {
        return intent.wants() == Wants.MUSIC ? new Held(intent, intent, false, 0, 0)
            : new Held(intent, null, false, intent.at().seq(), 0);
    }

    private static Held add(Held held, Intent next) {
        long last = held.last().at().seq();
        if (next.at().seq() < last || next.at().seq() == last && next.wants() == held.last().wants()) {
            return held;
        }
        if (next.at().seq() > last) {
            return taken(held, next).over(held.over(null));
        }
        // The same press, read otherwise: what it was first taken for never was, so it is written over what stood.
        Held stood = held.before();
        return stood == null ? fresh(next) : taken(stood, next).over(stood);
    }

    private static Held taken(Held held, Intent next) {
        return next.wants() == Wants.MUSIC ? new Held(next, next, false, held.quiet(), 0)
            : new Held(next, held.play(), held.seen(), next.at().seq(), 0);
    }

    /** The call of the intent pressed at {@code at} went out: only from now can what is seen be its doing. */
    synchronized void sent(Collection<PlayerId> players, Mark at, Mark out) {
        players.forEach(player -> rooms.computeIfPresent(player, (key, held) ->
            held.last().at().seq() == at.seq()
                ? new Held(held.last(), held.play(), held.seen(), held.quiet(), out.seq()) : held));
    }

    /** The call of the silence pressed at {@code at} ran. */
    synchronized void reached(Collection<PlayerId> players, Mark at) {
        players.forEach(player -> reached.put(player, at.seq()));
    }

    /**
     * Whether the last intent is a silence that reached the speaker: seen in the app, or one of ours that ran or was
     * seen to take. Only such a one ends what the room is owed; any other only holds it back.
     */
    synchronized boolean ended(PlayerId player) {
        Held held = rooms.get(player);
        return held != null && held.last().wants() == Wants.SILENCE
            && (held.last().app() || Long.valueOf(held.last().at().seq()).equals(reached.get(player)));
    }

    /**
     * A stop seen in the app. It replaces a wish for music, or an earlier stop of the app's; a pause pressed here
     * stands, as its own stop is what would be seen.
     */
    synchronized void appStop(Collection<PlayerId> players, PlayerId leader, Mark at) {
        Intent stop = new Intent(Wants.SILENCE, at, true, leader, Set.copyOf(players));
        players.forEach(player -> rooms.merge(player, fresh(stop), (held, offered) -> {
            if (held.last().wants() == Wants.SILENCE && !held.last().app()) {
                // Our own pause, seen to have taken.
                reached.put(player, held.last().at().seq());
                return held;
            }
            return add(held, stop);
        }));
    }

    /**
     * The coordinator reports playing. A stop seen in the app cannot stand against that. A pause pressed here ends
     * only on a change into playing that nothing of our own explains: not while a command of the group has still to
     * run, not while an earlier play of ours may yet bring its music, and not before the speaker has said it paused.
     * Music asked for is seen once its own call has gone out.
     */
    synchronized void playing(Collection<PlayerId> players, PlayerId leader, Playing report) {
        Intent start = new Intent(Wants.MUSIC, report.at(), true, leader, Set.copyOf(players));
        players.forEach(player -> rooms.computeIfPresent(player, (key, held) -> {
            if (held.last().wants() == Wants.MUSIC) {
                return held.sent() != 0 && report.at().seq() > held.sent()
                    ? new Held(held.last(), held.play(), true, held.quiet(), held.sent()) : held;
            }
            return ends(held, report) ? new Held(start, start, true, held.quiet(), report.at().seq()) : held;
        }));
    }

    private static boolean ends(Held held, Playing report) {
        Intent silence = held.last();
        if (report.at().seq() <= silence.at().seq()) {
            return false;
        }
        if (silence.app()) {
            return true;
        }
        return report.changed() && !report.pending() && !explained(held, report);
    }

    /** Whether something of our own from before the pause explains a change into playing. */
    private static boolean explained(Held held, Playing report) {
        long silence = held.last().at().seq();
        // Once the speaker has said our pause took, what plays next is no longer an earlier play's.
        boolean tookEffect = held.sent() != 0 && report.quietSeen() > held.sent();
        boolean earlierPlay = !tookEffect && held.play() != null && !held.seen()
            && held.play().at().seq() < silence;
        // It was opening or playing when our pause went out, and has not said it paused: the report is of before.
        boolean late = held.sent() != 0 && report.quietSeen() < held.sent() && report.stirred() < held.sent();
        // The music of a load of ours from before the pause, heard for the first time: ours, not anybody's wish.
        boolean ourLoad = report.ofLoad() != 0 && report.ofLoad() < silence;
        return earlierPlay || late || ourLoad;
    }

    /** A room that joins a group takes over the group's record; one that leaves keeps its own. */
    synchronized void joined(PlayerId member, PlayerId coordinator) {
        Held group = rooms.get(coordinator);
        if (group == null) {
            rooms.remove(member);
        } else {
            rooms.put(member, group);
            Long took = reached.get(coordinator);
            if (took != null) {
                reached.put(member, took);
            }
        }
    }

    /** An app's stop is undone: the music the person asked for is wanted again, as it was. */
    synchronized void undo(PlayerId player) {
        rooms.computeIfPresent(player, (key, held) -> {
            if (held.play() == null || !held.last().app() || held.last().wants() != Wants.SILENCE) {
                return held;
            }
            Intent again = new Intent(Wants.MUSIC, held.last().at(), true, held.play().leader(),
                held.play().group());
            return new Held(again, held.play(), false, held.quiet(), held.sent());
        });
    }

    synchronized Optional<Held> of(PlayerId player) {
        return Optional.ofNullable(rooms.get(player));
    }
}
