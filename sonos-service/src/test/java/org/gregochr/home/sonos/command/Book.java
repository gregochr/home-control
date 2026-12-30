package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableSet;
import java.util.TreeSet;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;

/** The memory of a test's household, told in the order things happen, with marks and numbers of its own. */
final class Book {

    private Memory memory = Memory.empty();
    private final Map<String, Integer> versions = new HashMap<>();
    private long seq;
    /** How many seconds an event is on its way before it is stamped, and then from its stamp to the memory. */
    private ToIntFunction<RoomEvent> outside = event -> 0;
    private ToIntFunction<RoomEvent> inside = event -> 0;
    private Consumer<Told> heard = told -> {
    };
    private final List<Held> held = new ArrayList<>();
    /** Whether the next report leaves its address out: none has been seen to, so rarely. */
    private BooleanSupplier nameless = () -> false;

    /** What has happened and not yet reached the service: it is stamped when it does. */
    private final List<Coming> coming = new ArrayList<>();

    /** How many reports of each room's speaker the service has stamped. */
    private final Map<String, Long> reported = new HashMap<>();

    /** When each room's last report reaches the service: the next one of that subscription can't come before it. */
    private final Map<String, Long> reportsDue = new HashMap<>();

    /** When the last event of each room's source reaches the memory: one source's events are told in their order. */
    private final Map<String, Long> toldDue = new HashMap<>();

    /** An event on its way there, made when it arrives; its number is its own, or 0 for that of its mark. */
    private record Coming(long due, String room, long number, Class<?> kind, Supplier<RoomEvent> event,
            boolean lost, Report report, long sent) {

        Coming asLost() {
            return new Coming(due, room, number, kind, event, true, report, sent);
        }
    }

    /**
     * A report of a speaker's subscription: its place in it, its {@code SEQ}, and what to undo at the speaker's end
     * should the service never be told what it said.
     */
    private record Report(long seq, Runnable unsaid, Runnable thrown) {
    }

    /** How far each room's speaker has counted, and how far the service has followed it. */
    private final Map<String, Long> counted = new HashMap<>();
    private final Map<String, Long> followed = new HashMap<>();
    /** What reads a speaker in full, told its room, when a gap shows. */
    private Consumer<String> gap = room -> {
    };
    private Runnable thrown = () -> {
    };

    /** From now, a gap in a subscription's {@code SEQ} is read in full by {@code read}. */
    void onGap(Consumer<String> read) {
        gap = read;
    }

    /** A report of the room's speaker that never gets here: the speaker counts on. */
    void lost(String room) {
        takeThrown();
        counted.merge(room, 1L, Long::sum);
    }

    /** Run should the next report be thrown away for showing a gap: what it would have told is then not told. */
    void whenThrown(Runnable act) {
        thrown = act;
    }

    private Runnable takeThrown() {
        Runnable next = thrown;
        thrown = () -> {
        };
        return next;
    }

    /**
     * A report as a speaker sends it, the next of its subscription. Should it show that one was lost, what it says is
     * thrown away and the speaker read in full (SeqTracker, Lane, EventProcessor.gap), and {@code unsaid} run.
     */
    void report(String room, Supplier<RoomEvent> event, long second, Runnable unsaid) {
        send(room, 0, event, second, new Report(counted.merge(room, 1L, Long::sum), unsaid, takeThrown()));
    }

    /** A stamped event on its way to the memory. */
    private record Held(long due, Told told, long sent) {
    }

    /**
     * From now, events are this long on their way before they are stamped and after (section 14), and {@code heard}
     * is called with each as it reaches the memory.
     */
    void tellLate(ToIntFunction<RoomEvent> before, ToIntFunction<RoomEvent> after, Consumer<Told> arrived) {
        outside = before;
        inside = after;
        heard = arrived;
    }

    /** From now, a report may leave its address out. */
    void someNameNoAddress(BooleanSupplier which) {
        nameless = which;
    }

    boolean namesNoAddress() {
        return nameless.getAsBoolean();
    }

    /** Stamps what has reached the service, and tells what is due. */
    void deliver(long second) {
        for (int i = 0; i < coming.size();) {
            if (coming.get(i).due() <= second) {
                arrive(coming.remove(i), second);
            } else {
                i++;
            }
        }
        for (int i = 0; i < held.size();) {
            if (held.get(i).due() <= second) {
                tell(held.remove(i).told(), second);
            } else {
                i++;
            }
        }
    }

    private void arrive(Coming event, long second) {
        if (event.lost()) {
            // It never gets here; what it would have drawn on the way is drawn still, so that nothing reshuffles.
            inside.applyAsInt(event.event().get());
        } else {
            land(event.room(), event.number(), event.event().get(), second, event.report(), event.sent());
        }
    }

    /** What has come from outside is stamped, unless it shows a gap. */
    private long land(String room, long number, RoomEvent event, long second, Report report, long sent) {
        if (report == null || !gapped(room, event, report)) {
            return stamp(room, number, event, second, false, sent);
        }
        // Thrown away: what it would have drawn on the way is drawn still, and it counts as a report that came.
        inside.applyAsInt(event);
        reported.merge(room, 1L, Long::sum);
        report.unsaid().run();
        report.thrown().run();
        gap.accept(room);
        return 0;
    }

    /** Whether one before it never came; a new subscription's first starts afresh. */
    private boolean gapped(String room, RoomEvent event, Report report) {
        long last = followed.getOrDefault(room, 0L);
        followed.put(room, report.seq());
        boolean first = event instanceof RoomEvent.Seen said && said.first();
        return !first && report.seq() > last + 1;
    }

    /**
     * The room's speaker goes out of reach: a report of its still on the way is lost (version 3, section 18).
     */
    void lostOnTheWay(String room) {
        // Newest first, so that the speaker is left as the oldest of them found it.
        for (int i = coming.size() - 1; i >= 0; i--) {
            Coming event = coming.get(i);
            if (event.room().equals(room) && !event.lost() && event.report() != null) {
                event.report().unsaid().run();
                event.report().thrown().run();
            }
        }
        coming.replaceAll(event -> event.room().equals(room) && event.kind() == RoomEvent.Seen.class
            ? event.asLost() : event);
    }

    /**
     * After a return, whose first report is on its way or already told: a silence noticed at or after it is never told,
     * as PlayerHealth voids one begun before a sign of life.
     */
    void voidedByWord(String room) {
        long word = Long.MIN_VALUE;
        for (Coming event : coming) {
            if (event.room().equals(room) && event.kind() == RoomEvent.Seen.class && !event.lost()) {
                word = Math.max(word, event.due());
            }
        }
        long by = word;
        coming.removeIf(event -> event.room().equals(room) && event.kind() == RoomEvent.Offline.class
            && event.due() >= by);
    }

    /** When each report that the room plays, still on its way, was sent. */
    NavigableSet<Long> playingOnItsWay(String room) {
        NavigableSet<Long> sent = new TreeSet<>();
        coming.stream().filter(event -> !event.lost() && event.room().equals(room)
            && saysItPlays(event.event().get())).forEach(event -> sent.add(event.sent()));
        held.stream().filter(event -> event.told().room().equals(room) && saysItPlays(event.told().what()))
            .forEach(event -> sent.add(event.sent()));
        return sent;
    }

    private static boolean saysItPlays(RoomEvent event) {
        return event instanceof RoomEvent.Seen report && report.from() == RoomEvent.From.REPORT
            && report.seen().doing() == Restore.Doing.PLAYING;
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

    /**
     * Tells something as it happens; its number is its mark's, 0 if it is still on its way to the service and so has
     * none yet.
     */
    long tell(String room, RoomEvent event, long second) {
        return send(room, 0, () -> event, second, null);
    }

    /**
     * What the shell sent and what came of it, told to the memory at once, before the room is asked again (section
     * 15). Its delay is drawn and thrown away, so that no other event's delay shifts.
     */
    long tellOwn(String room, RoomEvent event, long second) {
        return stamp(room, 0, event, second, true, second);
    }

    /** As above, with a number of its own. */
    void tellOwn(String room, long number, RoomEvent event, long second) {
        stamp(room, number, event, second, true, second);
    }

    /** As above, for what is made of what happened only when the service takes it in. */
    long tell(String room, Supplier<RoomEvent> event, long second) {
        return send(room, 0, event, second, null);
    }

    /** Stamps something now, and holds it until {@code due}. */
    void untold(String room, RoomEvent event, long second, long due) {
        Mark mark = mark(second);
        held.add(new Held(due, new Told(mark, mark.seq(), room, event), second));
    }

    /** Told as it happens, with no wait on the way and nothing drawn: its place is this one. */
    void atOnce(String room, RoomEvent event, long second) {
        stamp(room, 0, event, second, true, second);
    }

    long reports(String room) {
        return reported.getOrDefault(room, 0L);
    }

    /** Tells now what was seen when {@code mark} was taken. */
    void tellAsOf(Mark mark, String room, RoomEvent event, long second) {
        tell(new Told(mark, mark.seq(), room, event), second);
    }

    /** Tells something with a number of its own. */
    void tell(String room, long number, RoomEvent event, long second) {
        send(room, number, () -> event, second, null);
    }

    private long send(String room, long number, Supplier<RoomEvent> made, long second, Report counts) {
        RoomEvent event = made.get();
        long due = second + outside.applyAsInt(event);
        if (event instanceof RoomEvent.Seen report && report.from() == RoomEvent.From.REPORT) {
            // A speaker's reports are put in their own order before they are stamped (section 10).
            due = inOrder(room, due);
        } else if (event instanceof RoomEvent.Regrouped || event instanceof RoomEvent.Joined) {
            // The topology is the whole household's, read whole and told in its order (PLAN 5.3).
            due = inOrder("topology", due);
        }
        if (due > second) {
            coming.add(new Coming(due, room, number, event.getClass(), made, false, counts, second));
            return 0;
        }
        return land(room, number, event, second, counts, second);
    }

    private long inOrder(String source, long due) {
        long next = Math.max(due, reportsDue.getOrDefault(source, due));
        reportsDue.put(source, next);
        return next;
    }

    private long stamp(String room, long number, RoomEvent event, long second, boolean own, long sent) {
        if (event instanceof RoomEvent.Seen report && report.from() == RoomEvent.From.REPORT) {
            reported.merge(room, 1L, Long::sum);
        }
        Mark mark = mark(second);
        Told told = new Told(mark, number == 0 ? mark.seq() : number, room, event);
        String source = room + " " + source(event);
        long due = Math.max(second + inside.applyAsInt(event), toldDue.getOrDefault(source, second));
        toldDue.put(source, due);
        if (due > second && !own) {
            held.add(new Held(due, told, sent));
        } else {
            tell(told, second);
        }
        return mark.seq();
    }

    /** Who tells of it: a speaker's subscription, its health, the relay, or else the service's own commands. */
    private static String source(RoomEvent event) {
        return switch (event) {
            case RoomEvent.Seen seen -> seen.from().name();
            case RoomEvent.Offline _ -> "health";
            case RoomEvent.Judged _, RoomEvent.SoundBegins _ -> "relay";
            // Brought by another thread, so late on its own: it holds back nothing of the commands'.
            case RoomEvent.Joined _, RoomEvent.Regrouped _ -> "topology";
            default -> "commands";
        };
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
        coming.clear();
        reportsDue.clear();
        toldDue.clear();
        held.clear();
        // A new run subscribes anew: SEQ starts again.
        counted.clear();
        followed.clear();
    }
}
