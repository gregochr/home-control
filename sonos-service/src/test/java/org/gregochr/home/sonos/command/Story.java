package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.seconds;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Loaded;

/** A household's events as their sources number them. */
final class Story {
    private static final List<String> ADDRESSES = List.of(RELAY, DIRECT, ALBUM, "", "x-rincon:192.0.2.1");

    private final Random random;
    private final List<String> rooms;
    final List<Told> events = new ArrayList<>();
    private final List<Long> presses = new ArrayList<>();
    private final List<Long> pressAt = new ArrayList<>();
    private final List<Long> loads = new ArrayList<>();
    /** The presses that have run and the loads that have been answered: a source says each once. */
    private final List<Long> done = new ArrayList<>();
    long seq;
    long second;
    /** What the memory makes of what has been told in order, for a leave to be decided on. */
    private Memory sofar = Memory.empty();

    Story(long seed, List<String> rooms) {
        this.random = new Random(seed);
        this.rooms = rooms;
    }

    <T> T one(List<T> of) {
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

    void add(long number, String room, RoomEvent what) {
        events.add(new Told(new Mark(++seq, seconds(second)), number, room, what));
        sofar = sofar.tell(events.getLast(), seconds(second));
    }

    void next() {
        second += random.nextInt(4);
        String room = one(rooms);
        long number = seq + 1;
        switch (random.nextInt(12)) {
            case 0 -> {
                presses.add(number);
                pressAt.add(second);
                add(number, room, new RoomEvent.Press(coin(), coin(), coin()));
            }
            case 1 -> run(room);
            case 2 -> {
                loads.add(number);
                add(number, room, coin() ? Rooms.load(one(List.of(RoomEvent.By.values())), one(ADDRESSES), coin())
                    : new RoomEvent.PlainPlay(KEY, RELAY, Loaded.RELAY, seconds(second)));
            }
            case 3 -> answer(room);
            case 4, 5, 6 -> add(number, room, new RoomEvent.Seen(Rooms.look(random), Rooms.counted(random, second),
                one(List.of(RoomEvent.From.values())), random.nextInt(8) == 0 ? seconds(second) : RoomFacts.NEVER));
            case 7 -> add(number, room, new RoomEvent.Judged(one(List.of(Cause.values())),
                seconds(second - random.nextInt(20)), KEY, RELAY, Loaded.RELAY,
                seconds(second - random.nextInt(900))));
            case 8 -> add(number, room, ofTheDebt(room));
            case 9 -> add(number, room, ofTheService());
            case 10 -> add(number, room, ofTheGroup(room));
            default -> add(number, room, new RoomEvent.SoundBegins(Rooms.look(random), Rooms.counted(random, second)));
        }
    }

    private void answer(String room) {
        long load = earlier(loads);
        if (!done.contains(load)) {
            done.add(load);
            // Some were refused at the address: told by the load's number, so that nothing else drawn shifts.
            add(load, room, new RoomEvent.Answered(load, one(Rooms.outcomes()), coin(), load % 3 == 0));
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

    /** A leave of the debt the room has by now, as a decision made of it; one of no debt where it has none. */
    private RoomEvent ofTheDebt(String room) {
        Restore.Owed owed = sofar.of(room).owed();
        return owed == null ? new RoomEvent.Left(one(Rooms.whys()), 0, Cause.LOADED, 0, 0, seconds(second - 1))
            : RoomEvent.Left.of(one(Rooms.whys()), owed, seconds(second - 1));
    }

    private RoomEvent ofTheService() {
        return one(List.of(new RoomEvent.Waiting(true), new RoomEvent.Waiting(false), new RoomEvent.Judging(coin()),
            new RoomEvent.OtherPlayed(), new RoomEvent.Offline(KEY, RELAY, Loaded.RELAY, one(List.of(
                Doing.values())), anyTime(second)), new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY, anyTime(second))));
    }

    private RoomEvent ofTheGroup(String room) {
        String other = one(rooms);
        if (other.equals(room)) {
            return new RoomEvent.Regrouped(coin());
        }
        return coin() ? new RoomEvent.Inherit(other) : new RoomEvent.Joined(other);
    }

    private long anyTime(long second) {
        return seconds(random.nextInt((int) second + 1));
    }
}
