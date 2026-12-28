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
     */
    record Held(Intent last, Intent play, boolean seen, long quiet) {
    }

    private final Map<PlayerId, Held> rooms = new LinkedHashMap<>();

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
        return intent.wants() == Wants.MUSIC ? new Held(intent, intent, false, 0)
            : new Held(intent, null, false, intent.at().seq());
    }

    private static Held add(Held held, Intent next) {
        long last = held.last().at().seq();
        if (next.at().seq() < last || next.at().seq() == last && next.wants() == held.last().wants()) {
            return held;
        }
        return next.wants() == Wants.MUSIC ? new Held(next, next, false, held.quiet())
            : new Held(next, held.play(), held.seen(), next.at().seq());
    }

    /**
     * A stop seen in the app. It replaces a wish for music, or an earlier stop of the app's; a pause pressed here
     * stands, as its own stop is what would be seen.
     */
    synchronized void appStop(Collection<PlayerId> players, PlayerId leader, Mark at) {
        Intent stop = new Intent(Wants.SILENCE, at, true, leader, Set.copyOf(players));
        players.forEach(player -> rooms.merge(player, fresh(stop),
            (held, offered) -> held.last().wants() == Wants.SILENCE && !held.last().app() ? held : add(held, stop)));
    }

    /**
     * A change into playing seen in the app, after the room was reported stopped or paused at {@code quiet}: it ends
     * a silence that was asked before that report.
     */
    synchronized void appStart(Collection<PlayerId> players, PlayerId leader, Mark quiet, Mark at) {
        Intent start = new Intent(Wants.MUSIC, at, true, leader, Set.copyOf(players));
        players.forEach(player -> {
            Held held = rooms.get(player);
            if (held != null && held.last().wants() == Wants.SILENCE && quiet.seq() >= held.last().at().seq()) {
                rooms.put(player, new Held(start, start, true, held.quiet()));
            }
        });
    }

    /** The room's music was seen playing. */
    synchronized void seen(PlayerId player) {
        rooms.computeIfPresent(player, (key, held) -> held.last().wants() == Wants.MUSIC
            ? new Held(held.last(), held.play(), true, held.quiet()) : held);
    }

    /** An app's stop is undone: the music the person asked for is wanted again, as it was. */
    synchronized void undo(PlayerId player) {
        rooms.computeIfPresent(player, (key, held) -> {
            if (held.play() == null || !held.last().app() || held.last().wants() != Wants.SILENCE) {
                return held;
            }
            Intent again = new Intent(Wants.MUSIC, held.last().at(), true, held.play().leader(),
                held.play().group());
            return new Held(again, held.play(), false, held.quiet());
        });
    }

    synchronized Optional<Held> of(PlayerId player) {
        return Optional.ofNullable(rooms.get(player));
    }
}
