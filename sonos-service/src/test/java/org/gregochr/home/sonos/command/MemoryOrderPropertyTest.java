package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.junit.jupiter.api.Test;

/**
 * Version 3, section 10, the gate: whatever order events are told in, with any delay up to 30 s and any of them twice,
 * the facts are equal. Then the rules between sources: a press and a report within a second of it, either way round,
 * never make music after a pause that ran. Seeded, so that every run is the same run.
 */
class MemoryOrderPropertyTest {

    private static final int SEEDS = 4_000;
    private static final int EVENTS = 40;
    private static final List<String> ADDRESSES = List.of(RELAY, DIRECT, ALBUM, "", "x-rincon:192.0.2.1");

    /** A household's events as their sources number them. */
    private static final class Story {
        private final Random random;
        private final List<String> rooms;
        private final List<Told> events = new ArrayList<>();
        private final List<Long> presses = new ArrayList<>();
        private final List<Long> pressAt = new ArrayList<>();
        private final List<Long> loads = new ArrayList<>();
        /** The presses that have run and the loads that have been answered: a source says each once. */
        private final List<Long> done = new ArrayList<>();
        private long seq;
        private long second;

        private Story(long seed, List<String> rooms) {
            this.random = new Random(seed);
            this.rooms = rooms;
        }

        private <T> T one(List<T> of) {
            return of.get(random.nextInt(of.size()));
        }

        private boolean coin() {
            return random.nextBoolean();
        }

        private long earlier(List<Long> numbers) {
            // Mostly one of the last few, as a command's answer is.
            return numbers.isEmpty() ? 0 : numbers.get(numbers.size() - 1 - random.nextInt(Math.min(3,
                numbers.size())));
        }

        private void add(long number, String room, RoomEvent what) {
            events.add(new Told(new Mark(++seq, seconds(second)), number, room, what));
        }

        private void next() {
            second += random.nextInt(4);
            String room = one(rooms);
            long number = seq + 1;
            switch (random.nextInt(12)) {
                case 0 -> {
                    presses.add(number);
                    pressAt.add(second);
                    add(number, room, new RoomEvent.Press(coin(), coin()));
                }
                case 1 -> run(room);
                case 2 -> {
                    loads.add(number);
                    add(number, room, coin() ? Rooms.load(one(List.of(RoomEvent.By.values())), one(ADDRESSES), coin())
                        : new RoomEvent.PlainPlay(KEY, RELAY, Loaded.RELAY, seconds(second)));
                }
                case 3 -> answer(room);
                case 4, 5 -> add(number, room, new RoomEvent.Report(look(), evidence()));
                case 6 -> add(number, room, new RoomEvent.Read(look(), seconds(second + 1)));
                case 7 -> add(number, room, new RoomEvent.Judged(one(List.of(Cause.values())),
                    seconds(second - random.nextInt(20)), KEY, RELAY, Loaded.RELAY));
                case 8 -> add(number, room, ofTheDebt(room));
                case 9 -> add(number, room, ofTheService());
                case 10 -> add(number, room, ofTheGroup(room));
                default -> add(number, room, new RoomEvent.SoundBegins(look(), evidence()));
            }
        }

        private void answer(String room) {
            long load = earlier(loads);
            if (!done.contains(load)) {
                done.add(load);
                add(load, room, new RoomEvent.Answered(load, coin() ? Delivery.ANSWERED : one(maybe()), coin()));
            }
        }

        private void run(String room) {
            if (presses.isEmpty()) {
                return;
            }
            int which = presses.size() - 1 - random.nextInt(Math.min(2, presses.size()));
            // A play-or-pause goes stale after 5 s: that long only may a press be said to have done nothing.
            boolean fresh = second - pressAt.get(which) <= 5;
            RoomEvent.Did did = one(fresh ? List.of(RoomEvent.Did.values())
                : List.of(RoomEvent.Did.PAUSED, RoomEvent.Did.PLAYED));
            long press = presses.get(which);
            if (!done.contains(press)) {
                done.add(press);
                add(press, room, new RoomEvent.PressRan(press, did));
            }
        }

        private List<Delivery> maybe() {
            List<Delivery> all = new ArrayList<>(List.of(Delivery.values()));
            all.add(null);
            return all;
        }

        private Restore.Observation look() {
            return coin() ? seen(RELAY, one(List.of(Doing.values()))) : seen(one(ADDRESSES), one(List.of(
                Doing.values())));
        }

        private Evidence evidence() {
            return new Evidence(seconds(second - random.nextInt(6)), coin(), coin(), coin(), coin(), coin(), coin(),
                one(List.of(Restore.Ended.values())));
        }

        private RoomEvent ofTheDebt(String room) {
            long debt = 1 + random.nextInt((int) seq + 1);
            return coin() ? new RoomEvent.Left(one(List.of(Restore.Why.values())), debt, seconds(second - 1))
                : new RoomEvent.Restoring(debt);
        }

        private RoomEvent ofTheService() {
            return one(List.of(new RoomEvent.Waiting(true), new RoomEvent.Waiting(false), new RoomEvent.Judging(coin()),
                new RoomEvent.OtherPlayed(), new RoomEvent.Offline(KEY, RELAY, Loaded.RELAY, one(List.of(
                    Doing.values()))), new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY)));
        }

        private RoomEvent ofTheGroup(String room) {
            String other = one(rooms);
            if (other.equals(room)) {
                return new RoomEvent.Regrouped(coin());
            }
            return coin() ? new RoomEvent.Inherit(other) : new RoomEvent.Joined(other);
        }
    }

    private static Story story(long seed, List<String> rooms) {
        Story story = new Story(seed, rooms);
        for (int i = 0; i < EVENTS; i++) {
            story.next();
        }
        return story;
    }

    private static Memory told(List<Told> events) {
        Memory memory = Memory.empty();
        for (Told event : events) {
            memory = memory.tell(event, event.at().at());
        }
        return memory;
    }

    /** A telling: when, and what. */
    private record Telling(long now, int tie, Told what) {
    }

    private static Memory shaken(List<Told> events, Random random) {
        List<Telling> tellings = new ArrayList<>();
        for (Told event : events) {
            int copies = random.nextInt(5) == 0 ? 2 : 1;
            for (int copy = 0; copy < copies; copy++) {
                long delay = random.nextInt(8) == 0 ? seconds(30) : (long) (random.nextDouble() * seconds(30));
                tellings.add(new Telling(event.at().at() + delay, random.nextInt(), event));
            }
        }
        tellings.sort(Comparator.comparingLong(Telling::now).thenComparingInt(Telling::tie));
        Memory memory = Memory.empty();
        for (Telling telling : tellings) {
            memory = memory.tell(telling.what(), telling.now());
        }
        return memory;
    }

    private static void sameInAnyOrder(List<String> rooms) {
        for (long seed = 0; seed < SEEDS; seed++) {
            List<Told> events = story(seed, rooms).events;
            Memory inOrder = told(events);
            Memory other = shaken(events, new Random(~seed));
            for (String room : rooms) {
                assertThat(other.of(room)).as("seed %d room %s", seed, room).isEqualTo(inOrder.of(room));
            }
        }
    }

    @Test
    void oneRoomsFactsAreTheSameInAnyOrder() {
        sameInAnyOrder(List.of("1"));
    }

    @Test
    void theFactsOfTwoRoomsThatGroupAreTheSameInAnyOrder() {
        sameInAnyOrder(List.of("1", "2"));
    }

    @Test
    void aPressAndAReportWithinASecondNeverMakeMusicAfterAPauseThatRan() {
        for (long seed = 0; seed < SEEDS; seed++) {
            Story story = story(seed, List.of("1"));
            Doing doing = story.one(List.of(Doing.values()));
            String address = story.one(List.of(RELAY, DIRECT, ALBUM));
            story.second += 1;
            for (boolean reportFirst : new boolean[] {true, false}) {
                List<Told> events = new ArrayList<>(story.events);
                long first = story.seq + 1;
                // The press's number is that of its own telling.
                long press = reportFirst ? first + 1 : first;
                RoomEvent report = new RoomEvent.Report(seen(address, doing), Evidence.none());
                RoomEvent pause = new RoomEvent.Press(false, false);
                events.add(new Told(new Mark(first, seconds(story.second)), first, "1",
                    reportFirst ? report : pause));
                events.add(new Told(new Mark(first + 1, seconds(story.second)), first + 1, "1",
                    reportFirst ? pause : report));
                events.add(new Told(new Mark(first + 2, seconds(story.second)), press, "1",
                    new RoomEvent.PressRan(press, RoomEvent.Did.PAUSED)));

                RoomFacts facts = told(events).of("1");

                assertThat(facts.last()).as("seed %d, report first %s", seed, reportFirst)
                    .isEqualTo(RoomFacts.Last.SILENCE);
                assertThat(facts.quickStop()).isFalse();
            }
        }
    }
}
