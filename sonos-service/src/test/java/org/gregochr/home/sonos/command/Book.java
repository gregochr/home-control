package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;

/** The memory of a test's household, told in the order things happen, with marks and numbers of its own. */
final class Book {

    private Memory memory = Memory.empty();
    private final Map<String, Integer> versions = new HashMap<>();
    private long seq;
    /** How many seconds late an event is told. */
    private ToIntFunction<RoomEvent> late = event -> 0;
    private Consumer<Told> heard = told -> {
    };
    private final List<Held> held = new ArrayList<>();

    /** An event on its way. */
    private record Held(long due, Told told) {
    }

    /** From now, events are told this late, and {@code heard} is called with each as it arrives. */
    void tellLate(ToIntFunction<RoomEvent> by, Consumer<Told> arrived) {
        late = by;
        heard = arrived;
    }

    /** Tells what is due. */
    void deliver(long second) {
        for (int i = 0; i < held.size();) {
            if (held.get(i).due() <= second) {
                tell(held.remove(i).told(), second);
            } else {
                i++;
            }
        }
    }

    /** Whether a report that the room plays is still on its way. */
    boolean playingOnItsWay(String room) {
        return held.stream().anyMatch(event -> event.told().room().equals(room)
            && event.told().what() instanceof RoomEvent.Seen report
            && report.from() == RoomEvent.From.REPORT
            && report.seen().doing() == Restore.Doing.PLAYING);
    }

    /** The number of the newest mark. */
    long seq() {
        return seq;
    }

    long stale() {
        return memory.stale();
    }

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
        send(new Told(mark, mark.seq(), room, event), second);
        return mark.seq();
    }

    /** Stamps something now, and holds it until {@code due}. */
    void untold(String room, RoomEvent event, long second, long due) {
        Mark mark = mark(second);
        held.add(new Held(due, new Told(mark, mark.seq(), room, event)));
    }

    /** Tells something with a number of its own. */
    void tell(String room, long number, RoomEvent event, long second) {
        send(new Told(mark(second), number, room, event), second);
    }

    private void send(Told told, long second) {
        int by = late.applyAsInt(told.what());
        if (by > 0) {
            held.add(new Held(second + by, told));
        } else {
            tell(told, second);
        }
    }

    private void tell(Told told, long second) {
        memory = memory.tell(told, seconds(second));
        versions.merge(told.room(), 1, Integer::sum);
        heard.accept(told);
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
        held.clear();
    }
}
