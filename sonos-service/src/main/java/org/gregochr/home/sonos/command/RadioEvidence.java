package org.gregochr.home.sonos.command;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.LongSupplier;

import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;

/**
 * What is known of each group's speakers, noted as it comes and read afterwards: whether a cut of its station was
 * heard (docs/STEP-13.md section 6). A group is named by its coordinator. Thread safe.
 */
final class RadioEvidence {

    /** The most notes kept of one group; an older one that falls off leaves its time unknown. */
    static final int KEPT = 64;

    /** What a group made of a time. */
    enum Heard {
        YES, NO, CANNOT_TELL
    }

    private enum Seen {
        PLAYING, BUFFERING, STOPPED, PAUSED, UNKNOWN, COMMAND, MOVED_OFF
    }

    private record Note(long at, Seen seen) {
    }

    private final LongSupplier ticker;
    private final Map<PlayerId, Deque<Note>> notes = new HashMap<>();

    RadioEvidence(LongSupplier ticker) {
        this.ticker = ticker;
    }

    /** A speaker's report of its transport. */
    void transport(PlayerId group, TransportState state) {
        note(group, switch (state) {
            case PLAYING -> Seen.PLAYING;
            case TRANSITIONING -> Seen.BUFFERING;
            case STOPPED, NO_MEDIA -> Seen.STOPPED;
            case PAUSED -> Seen.PAUSED;
        });
    }

    /** Forgets the groups of players that are no longer of the household. */
    synchronized void retain(Collection<PlayerId> household) {
        notes.keySet().retainAll(household);
    }

    /** The group's reports have been lost: what it does is not known until it next says. */
    void lost(PlayerId group) {
        note(group, Seen.UNKNOWN);
    }

    /** A command has acted on the group: what it does next may be the command's doing. */
    void commanded(PlayerId group) {
        note(group, Seen.COMMAND);
    }

    /** The service's own recovery has moved the group off the relay because its station was silent. */
    void movedOff(PlayerId group) {
        note(group, Seen.MOVED_OFF);
    }

    /**
     * Whether a group heard a cut that lasted, with its settling, from one time to another. It did if it left playing
     * with no command to explain it, or was moved off; it did not if it played all along.
     */
    synchronized Heard heard(PlayerId group, long from, long to) {
        List<Note> all = List.copyOf(notes.getOrDefault(group, new ArrayDeque<>()));
        if (all.stream().anyMatch(note -> note.seen() == Seen.MOVED_OFF && within(note, from, to))) {
            return Heard.YES;
        }
        boolean playing = all.stream().filter(note -> note.at() - from <= 0 && isState(note.seen()))
            .reduce((earlier, later) -> later).filter(note -> note.seen() == Seen.PLAYING).isPresent();
        boolean commanded = false;
        for (Note note : all) {
            if (!within(note, from, to)) {
                continue;
            }
            switch (note.seen()) {
                case COMMAND -> commanded = true;
                case BUFFERING, STOPPED -> {
                    return playing && !commanded ? Heard.YES : Heard.CANNOT_TELL;
                }
                case PAUSED, UNKNOWN -> {
                    return Heard.CANNOT_TELL;
                }
                default -> {
                    // Playing on.
                }
            }
        }
        return playing ? Heard.NO : Heard.CANNOT_TELL;
    }

    /**
     * When the group stopped, after one time and no later than another, with no command, pause or move of this
     * service's to explain it.
     */
    synchronized OptionalLong stopped(PlayerId group, long after, long to) {
        boolean explained = false;
        Seen before = null;
        for (Note note : notes.getOrDefault(group, new ArrayDeque<>())) {
            switch (note.seen()) {
                case PLAYING -> explained = false;
                case COMMAND, MOVED_OFF, PAUSED -> explained = true;
                case STOPPED -> {
                    if (!explained && before != Seen.STOPPED && within(note, after, to)) {
                        return OptionalLong.of(note.at());
                    }
                }
                default -> {
                    // Buffering and lost reports explain nothing.
                }
            }
            before = isState(note.seen()) ? note.seen() : before;
        }
        return OptionalLong.empty();
    }

    private synchronized void note(PlayerId group, Seen seen) {
        Deque<Note> kept = notes.computeIfAbsent(group, any -> new ArrayDeque<>());
        kept.addLast(new Note(ticker.getAsLong(), seen));
        if (kept.size() > KEPT) {
            kept.pollFirst();
        }
    }

    private static boolean within(Note note, long after, long to) {
        return note.at() - after > 0 && note.at() - to <= 0;
    }

    private static boolean isState(Seen seen) {
        return seen != Seen.COMMAND && seen != Seen.MOVED_OFF;
    }
}
