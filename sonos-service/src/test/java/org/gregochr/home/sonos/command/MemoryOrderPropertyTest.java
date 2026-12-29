package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.junit.jupiter.api.Test;

/**
 * Version 3, section 10, the gate: whatever order events are told in, with any delay up to 30 s and any of them twice,
 * the facts are equal. Then the rules between sources: a press and a report within a second of it, either way round,
 * never make music after a pause that ran. Seeded, so that every run is the same run.
 */
class MemoryOrderPropertyTest {

    private static final int SEEDS = 4_000;
    private static final int EVENTS = 40;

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

    /** The property says nothing of leaves unless the stories have some that are decided on a debt and end it. */
    @Test
    void theStoriesLetDebtsGo() {
        long ended = 0;
        for (long seed = 0; seed < SEEDS; seed++) {
            Memory memory = Memory.empty();
            for (Told event : story(seed, List.of("1")).events) {
                boolean owed = memory.of("1").owed() != null;
                memory = memory.tell(event, event.at().at());
                if (event.what() instanceof RoomEvent.Left && owed && memory.of("1").owed() == null) {
                    ended++;
                }
            }
        }
        assertThat(ended).isGreaterThan(SEEDS / 4);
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
                RoomEvent report = new RoomEvent.Seen(seen(address, doing), Evidence.none(),
                    RoomEvent.From.REPORT, RoomFacts.NEVER);
                RoomEvent pause = new RoomEvent.Press(false, false, false);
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
