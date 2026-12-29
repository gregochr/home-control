package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.ended;
import static org.gregochr.home.sonos.command.Rooms.joinedOnly;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.oldListener;
import static org.gregochr.home.sonos.command.Rooms.plainPlay;
import static org.gregochr.home.sonos.command.Rooms.read;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Why;
import org.gregochr.home.sonos.command.Rooms.Room;
import org.junit.jupiter.api.Test;

/**
 * The whole decision: every run of three things learned after nothing, after a move, after four restores and after
 * two loads without an answer, against every read, at times either side of its waits. What must hold of every answer,
 * and that every row is met.
 */
class RestoreWalkTest {

    private static final long TEN_MINUTES = 600;

    private static final List<BiConsumer<Room, Long>> EVENTS = events();

    private static final List<Observation> READS = reads();
    private static final List<Evidence> HEARD = List.of(nobody(), joinedOnly(), listening(), oldListener(),
        ended(Ended.BY_SPEAKER), ended(Ended.STUCK));
    private static final long[] LATER = {1, 9, 40, 700};

    private static BiConsumer<Room, Long> told(RoomEvent event) {
        return (room, second) -> room.at(second, event);
    }

    private static List<BiConsumer<Room, Long>> events() {
        List<BiConsumer<Room, Long>> events = new ArrayList<>(List.of(
            (room, t) -> room.pressed(t, true), (room, t) -> room.pressed(t, false),
            (room, t) -> room.refused(t, true), (room, t) -> room.refused(t, false),
            told(new RoomEvent.Waiting(true)), told(new RoomEvent.Judging(true)),
            told(load(RoomEvent.By.PRESS, RELAY, false)), told(load(RoomEvent.By.MOVE, RELAY, true)),
            told(load(RoomEvent.By.RESTORE, DIRECT, false)),
            (room, t) -> room.answered(t, Delivery.ANSWERED, false),
            (room, t) -> room.answered(t, Delivery.ANSWERED, true),
            (room, t) -> room.answered(t, Delivery.UNSURE, false), (room, t) -> room.answered(t, null, false),
            told(plainPlay(RELAY)), told(new RoomEvent.OtherPlayed()),
            (room, t) -> {
                if (room.owed() != null) {
                    room.restoring(t);
                }
            },
            (room, t) -> room.reports(t, RELAY, Doing.PLAYING, listening()),
            told(report(RELAY, Doing.STOPPED)), told(report(RELAY, Doing.PAUSED)),
            told(report(RELAY, Doing.TRANSITIONING)), told(report(DIRECT, Doing.PLAYING)),
            told(report(DIRECT, Doing.STOPPED)), told(report("", Doing.STOPPED)),
            told(report("x-rincon:192.0.2.1", Doing.PLAYING)), told(report(ALBUM, Doing.PLAYING))));
        events.add((room, t) -> room.at(t, read(RELAY, Doing.STOPPED)));
        events.add(told(Rooms.look(Observation.none())));
        events.add((room, t) -> room.at(t, judged(Cause.STATION_FAILED, t)));
        events.add((room, t) -> room.at(t, judged(Cause.LISTENER_LOST, t)));
        events.add((room, t) -> room.at(t, judged(Cause.LEFT_OVER, t)));
        events.add(told(offline(Doing.PLAYING)));
        events.add(told(new RoomEvent.Closing(KEY, RELAY, Restore.Loaded.RELAY, Rooms.NOW)));
        events.add(told(new RoomEvent.Regrouped(false)));
        events.add(told(new RoomEvent.Regrouped(true)));
        return events;
    }

    private static List<Observation> reads() {
        List<Observation> reads = new ArrayList<>(List.of(Observation.none()));
        for (String address : List.of(RELAY, DIRECT, ALBUM, "other", "", "x-rincon:192.0.2.1")) {
            for (Doing doing : Doing.values()) {
                reads.add(seen(address, doing));
            }
        }
        return reads;
    }

    private static List<Room> starts() {
        Room fresh = new Room();
        Room moved = Rooms.loaded(RoomEvent.By.MOVE, RELAY, false);
        Room four = Rooms.loaded(RoomEvent.By.MOVE, RELAY, false);
        for (int restore = 0; restore < 4; restore++) {
            four.at(1, load(RoomEvent.By.RESTORE, DIRECT, false)).answered(1, Delivery.ANSWERED, false);
        }
        Room unsure = new Room().at(0, load(RoomEvent.By.MOVE, RELAY, true)).answered(0, Delivery.UNSURE, false);
        // A favourite on an empty speaker, without an answer.
        Room empty = new Room().at(0, new RoomEvent.LoadSent(RoomEvent.By.MOVE, KEY, RELAY, Restore.Loaded.RELAY, "",
            false, RoomFacts.NEVER)).answered(0, Delivery.UNSURE, false);
        return List.of(fresh, moved, four, unsure, empty);
    }

    /** Each distinct facts, and when its last event was learned. */
    private static Map<RoomFacts, Room> facts() {
        Map<RoomFacts, Room> all = new LinkedHashMap<>();
        for (Room start : starts()) {
            for (BiConsumer<Room, Long> first : EVENTS) {
                for (BiConsumer<Room, Long> second : EVENTS) {
                    for (BiConsumer<Room, Long> third : EVENTS) {
                        Room room = start.copy();
                        first.accept(room, 2L);
                        second.accept(room, 4L);
                        third.accept(room, 6L);
                        all.putIfAbsent(room.facts(), room);
                    }
                }
            }
        }
        return all;
    }

    @Test
    void noAnswerBreaksWhatMustAlwaysHoldAndEveryRowIsMet() {
        List<String> broken = new ArrayList<>();
        Set<Integer> rows = new TreeSet<>();
        facts().values().forEach(room -> {
            for (Observation seen : READS) {
                for (Evidence heard : HEARD) {
                    for (long later : LATER) {
                        check(room, seen, heard, 6 + later, true, broken, rows);
                        // Asked again where no heir is known of the room that leads instead.
                        if (!room.facts().leads()) {
                            check(room, seen, heard, 6 + later, false, broken, rows);
                        }
                    }
                }
            }
        });
        assertThat(broken).isEmpty();
        assertThat(rows).as("rows met")
            // Row 21 has no answer of its own: a stop that is a person's is the last intent, and row 4 says so.
            .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 24).filter(row -> row != 21)
                .boxed().toList());
    }

    private static void check(Room room, Observation seen, Evidence heard, long second, boolean heirKnown,
                              List<String> broken, Set<Integer> rows) {
        RoomFacts facts = room.facts();
        Restore.Decision decision = heirKnown ? room.decide(second, seen, heard)
            : room.decideWithNoHeir(second, seen, heard);
        long now = seconds(second);
        String wrong = switch (decision) {
            case Restore.Send _ -> wrongSend(facts, seen, room.counted(heard), now, heirKnown);
            case Restore.Wait wait -> wrongWait(room, seen, heard, now, wait, heirKnown);
            case Restore.Leave leave -> !heirKnown && leave.why() == Why.HANDED_ON ? "handed to nobody"
                : wrongLeave(facts, seen, leave.why(), now);
        };
        if (wrong != null && broken.size() < 5) {
            broken.add(wrong + ": " + facts + " " + seen + " " + heard + " at " + second);
        }
        if (heirKnown) {
            rows.add(row(facts, seen, decision, now));
        }
    }

    private static boolean follows(Observation seen) {
        return seen.address() != null && seen.address().startsWith("x-rincon:");
    }

    private static boolean atRest(Observation seen) {
        return seen.doing() == Doing.STOPPED || seen.doing() == Doing.PAUSED;
    }

    private static boolean ours(Observation seen) {
        return seen.relayed() || seen.direct();
    }

    private static boolean expired(RoomFacts facts, long now) {
        return now - facts.owed().madeAt() >= seconds(TEN_MINUTES);
    }

    /** Sound as the text says it, written here and not asked of the code. */
    private static boolean sounds(Observation seen, Evidence heard) {
        return seen.doing() == Doing.PLAYING
            && (seen.direct() || seen.relayed() && heard.connectedSent() && heard.joinedSent());
    }

    private static String wrongSend(RoomFacts facts, Observation seen, Evidence heard, long now,
                                    boolean heirKnown) {
        String address = wrongAddress(facts, seen);
        if (address != null) {
            return address;
        }
        if (facts.last() == RoomFacts.Last.SILENCE && !facts.quickStop()) {
            return "sent into a silence";
        }
        boolean neverSounds = facts.owed().cause() == Cause.LEFT_OVER || facts.owed().cause() == Cause.HANDED_BACK;
        if (!facts.closing() && !neverSounds && sounds(seen, heard)) {
            return "sent on sound";
        }
        return theRoomsToSend(facts, now, heirKnown) ? null : "sent when not the room's to send";
    }

    private static String wrongAddress(RoomFacts facts, Observation seen) {
        if (seen.address() == null || follows(seen)) {
            return "sent unread or to a follower";
        }
        if (seen.doing() == Doing.PLAYING && !seen.relayed()) {
            return "sent over sound";
        }
        boolean chosen = !ours(seen) && !seen.address().isEmpty();
        String replaced = facts.owed().replaced();
        return chosen && replaced != null && !seen.address().equals(replaced) ? "sent over something else" : null;
    }

    /** The leader's; or, at shutdown with no heir known, whoever the read says holds what is owed (row 7). */
    private static boolean theRoomsToSend(RoomFacts facts, long now, boolean heirKnown) {
        boolean theirs = facts.leads() || facts.closing() && !heirKnown;
        return theirs && (facts.closing() || facts.owed().tries() < 5) && !expired(facts, now);
    }

    private static String wrongWait(Room room, Observation seen, Evidence heard, long now, Restore.Wait wait,
                                    boolean heirKnown) {
        RoomFacts facts = room.facts();
        if (facts.closing() && !facts.commandWaiting()) {
            return "waited at shutdown";
        }
        if (wait.until() - now <= 0 || wait.until() - (facts.owed().madeAt() + seconds(TEN_MINUTES)) > 0) {
            return "a wait that is not ahead, or past the debt's end";
        }
        // Rows 8 and 9 wait before the speaker's state is looked at at all: what they were waiting on is not this.
        if (facts.asked() || facts.regroupedAt() != RoomFacts.NEVER) {
            return null;
        }
        Evidence counted = room.counted(heard);
        Restore.Decision then = Restore.decide(facts, seen, counted, wait.until(), heirKnown);
        return then.equals(new Restore.Leave(Why.STOPPED_BY_PERSON)) ? "waiting made a stop a person's" : null;
    }

    private static String wrongLeave(RoomFacts facts, Observation seen, Why why, long now) {
        boolean right = switch (why) {
            case NOTHING_OWED, EXPIRED, SILENCED, HANDED_ON, GAVE_UP -> rightByTheFacts(facts, why, now);
            case UNREACHABLE, CHOSEN_ELSE, PAUSED, STOPPED_BY_PERSON, PAID -> rightByTheRead(facts, seen, why);
        };
        return right ? null : "left " + why + " wrongly";
    }

    private static boolean rightByTheFacts(RoomFacts facts, Why why, long now) {
        if (why == Why.NOTHING_OWED) {
            return facts.owed() == null;
        }
        if (why == Why.SILENCED) {
            return facts.last() == RoomFacts.Last.SILENCE && !facts.quickStop();
        }
        if (why == Why.HANDED_ON) {
            return !facts.leads();
        }
        return why == Why.EXPIRED ? expired(facts, now) : facts.owed().tries() >= 5 && !facts.closing();
    }

    private static boolean rightByTheRead(RoomFacts facts, Observation seen, Why why) {
        if (why == Why.PAUSED) {
            return seen.doing() == Doing.PAUSED;
        }
        if (why == Why.STOPPED_BY_PERSON) {
            return seen.doing() == Doing.STOPPED && !facts.quickStop();
        }
        if (why == Why.PAID) {
            return seen.doing() == Doing.PLAYING && ours(seen);
        }
        return why == Why.UNREACHABLE ? facts.closing() && seen.address() == null : somethingElse(facts, seen);
    }

    /** What may be taken for something chosen. */
    private static boolean somethingElse(RoomFacts facts, Observation seen) {
        boolean notOurs = follows(seen) || !ours(seen);
        boolean own = seen.direct() && facts.owed().delivery() == Delivery.ANSWERED;
        return notOurs || own || facts.closing();
    }

    /** Which row of version 3 answered, told from what it answered and what it was asked. */
    private static int row(RoomFacts facts, Observation seen, Restore.Decision decision, long now) {
        if (decision instanceof Restore.Leave leave) {
            return rowOfLeave(facts, seen, leave.why());
        }
        if (decision instanceof Restore.Wait wait) {
            return rowOfWait(facts, seen, wait, now);
        }
        if ("".equals(seen.address())) {
            return facts.owed().cause() == Cause.OUT_OF_REACH ? 12 : 13;
        }
        return ours(seen) ? 24 : 17;
    }

    private static final Map<Why, Integer> ONE_ROW = Map.of(Why.NOTHING_OWED, 1, Why.EXPIRED, 2, Why.HANDED_ON, 7,
        Why.UNREACHABLE, 10, Why.PAID, 19, Why.GAVE_UP, 23);

    private static int rowOfLeave(RoomFacts facts, Observation seen, Why why) {
        return switch (why) {
            case SILENCED -> facts.reached() ? 4 : 5;
            case CHOSEN_ELSE -> rowOfSomethingElse(facts, seen);
            case PAUSED -> ours(seen) ? 20 : 16;
            case STOPPED_BY_PERSON -> 16;
            default -> ONE_ROW.get(why);
        };
    }

    private static int rowOfSomethingElse(RoomFacts facts, Observation seen) {
        if (follows(seen)) {
            return 11;
        }
        if ("".equals(seen.address())) {
            return 14;
        }
        return facts.closing() && !atRest(seen) && ALBUM.equals(seen.address()) ? 15 : 18;
    }

    private static int rowOfWait(RoomFacts facts, Observation seen, Restore.Wait wait, long now) {
        if (facts.commandWaiting() || facts.judging()) {
            return 3;
        }
        if (facts.last() == RoomFacts.Last.SILENCE && !facts.reached()) {
            return 6;
        }
        if (facts.regroupedAt() != RoomFacts.NEVER && wait.until() == facts.regroupedAt() + seconds(10)) {
            return 8;
        }
        if (facts.asked() && wait.until() == facts.wish().musicPressedAt() + seconds(10)) {
            return 9;
        }
        return rowByTheRead(seen, wait, now);
    }

    private static int rowByTheRead(Observation seen, Restore.Wait wait, long now) {
        if (seen.address() == null) {
            return 10;
        }
        if (follows(seen)) {
            return 11;
        }
        return wait.until() == now + seconds(60) ? 15 : 22;
    }
}
