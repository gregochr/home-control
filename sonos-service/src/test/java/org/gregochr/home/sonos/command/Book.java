package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

/** The memory of a test's household, told in the order things happen, with marks and numbers of its own. */
final class Book {

    private Memory memory = Memory.empty();
    private final Map<String, Integer> versions = new HashMap<>();
    private long seq;

    static long seconds(long second) {
        return Duration.ofSeconds(second).toNanos();
    }

    /** The next moment, at this second. */
    Mark mark(long second) {
        return new Mark(++seq, seconds(second));
    }

    /** Tells something as it happens; its number is its mark's. */
    long tell(String room, RoomEvent event, long second) {
        Mark mark = mark(second);
        tell(new Told(mark, mark.seq(), room, event), second);
        return mark.seq();
    }

    /** Tells something with a number of its own. */
    void tell(String room, long number, RoomEvent event, long second) {
        tell(new Told(mark(second), number, room, event), second);
    }

    private void tell(Told told, long second) {
        memory = memory.tell(told, seconds(second));
        versions.merge(told.room(), 1, Integer::sum);
    }

    RoomFacts of(String room) {
        return memory.of(room);
    }

    /** How often the room has been told of. */
    int version(String room) {
        return versions.getOrDefault(room, 0);
    }

    /** A new run knows nothing. */
    void forget() {
        memory = Memory.empty();
    }
}
