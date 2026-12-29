package org.gregochr.home.sonos.command;

import java.time.Duration;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;

/** The words the decision's tests are written in: a room's facts built event by event, times in seconds. */
final class Rooms {

    /** For a sound: the room has it as the event is told. */
    static final long NOW = Long.MAX_VALUE;

    static final String KEY = "radio";
    static final String RELAY = "relay";
    static final String DIRECT = "direct";
    static final String OTHER = "x-sonos-htastream:other";
    static final String ALBUM = "album";
    /** Another station of ours: its relay address, and its own. */
    static final String OTHER_RELAY = "other-relay";
    static final String OTHER_DIRECT = "other-direct";

    /** Facts, and the order they were told in. */
    static final class Room {
        private RoomFacts facts = RoomFacts.fresh();
        private long seq;
        private long load;
        private long press;

        /** The number of the last load told. */
        long load() {
            return load;
        }

        /** The number of the last press told. */
        long press() {
            return press;
        }

        Room at(long second, RoomEvent event) {
            return at(second, ++seq, event);
        }

        /** A loss told as the room has sound carries the moment it is told. */
        private static long sound(long sound, long second) {
            return sound == NOW ? seconds(second) : sound;
        }

        /** A restore written without when its read began was decided on a read made as it goes. */
        private RoomEvent named(long second, RoomEvent event) {
            if (event instanceof RoomEvent.Offline offline) {
                return new RoomEvent.Offline(offline.key(), offline.address(), offline.loaded(), offline.doing(),
                    sound(offline.sound(), second));
            }
            if (event instanceof RoomEvent.Closing shut) {
                return new RoomEvent.Closing(shut.key(), shut.address(), shut.loaded(), sound(shut.sound(), second));
            }
            if (event instanceof RoomEvent.LoadSent sent && sent.by() == RoomEvent.By.RESTORE && sent.readAt() == 0) {
                return new RoomEvent.LoadSent(sent.by(), sent.key(), sent.address(), sent.loaded(), sent.replaced(),
                    sent.replacedPlaying(), sent.pressedAt(), seconds(second));
            }
            return event;
        }

        private Room at(long second, long number, RoomEvent told) {
            RoomEvent event = named(second, told);
            if (event instanceof RoomEvent.LoadSent || event instanceof RoomEvent.PlainPlay) {
                load = number;
            } else if (event instanceof RoomEvent.Press) {
                press = number;
            }
            facts = facts.on(event, new Mark(number, seconds(second)), number);
            return this;
        }

        /** A room of its own that starts as this one is. */
        Room copy() {
            Room room = new Room();
            room.facts = facts;
            room.seq = seq;
            room.load = load;
            room.press = press;
            return room;
        }

        /** The answer to the last load. */
        Room answered(long second, Delivery how, boolean failed) {
            return at(second, new RoomEvent.Answered(load, how, failed));
        }

        /** The run of the last press. */
        Room ran(long second, RoomEvent.Did did) {
            return at(second, new RoomEvent.PressRan(press, did));
        }

        /** A press that ran at once: a pause, or a play. */
        Room pressed(long second, boolean music) {
            return at(second, new RoomEvent.Press(music, false, false))
                .ran(second, music ? RoomEvent.Did.PLAYED : RoomEvent.Did.PAUSED);
        }

        /** A press that never reached the speaker. */
        Room refused(long second, boolean music) {
            return at(second, new RoomEvent.Press(music, false, false));
        }

        /** The debt ends. */
        Room left(long second, Restore.Why why, long readAt) {
            return at(second, facts.owed() == null
                ? new RoomEvent.Left(why, 0, Restore.Cause.LOADED, 0, 0, seconds(readAt))
                : RoomEvent.Left.of(why, facts.owed(), seconds(readAt)));
        }

        /** A restore of the debt goes. */
        /** A restore goes out and is answered. */
        Room restoring(long second) {
            return at(second, Rooms.load(RoomEvent.By.RESTORE, DIRECT, false))
                .answered(second, Delivery.ANSWERED, false);
        }

        /** Takes over from another. */
        Room inherits(long second, RoomFacts from) {
            facts = facts.inheriting(from, new Mark(++seq, seconds(second)));
            return this;
        }

        RoomFacts facts() {
            return facts;
        }

        Restore.Owed owed() {
            return facts.owed();
        }

        Restore.Decision decide(long second, Observation seen, Evidence heard) {
            return Restore.decide(facts, seen, counted(heard), seconds(second), true);
        }

        Restore.Decision decideWithNoHeir(long second, Observation seen, Evidence heard) {
            return Restore.decide(facts, seen, counted(heard), seconds(second), false);
        }

        /** The evidence as the shell gives it: counted from the debt's own {@code from}. */
        Evidence counted(Evidence heard) {
            return facts.owed() == null ? heard : from(facts.owed(), heard);
        }

        /** A read, with this evidence, as the shell tells one before it asks. */
        Room reads(long second, String address, Doing doing, Evidence heard) {
            return at(second, new RoomEvent.Seen(seen(address, doing), counted(heard),
                RoomEvent.From.READ, RoomFacts.NEVER));
        }

        /** A report heard with this evidence. */
        Room reports(long second, String address, Doing doing, Evidence heard) {
            return at(second, new RoomEvent.Seen(seen(address, doing), counted(heard),
                RoomEvent.From.REPORT, RoomFacts.NEVER));
        }
    }

    private Rooms() {
    }

    static Evidence from(Restore.Owed owed, Evidence heard) {
        return new Evidence(owed.from(), heard.joined(), heard.joinedSent(), heard.sent(), heard.connected(),
            heard.connectedSent(), heard.stationFresh(), heard.ending());
    }

    static long seconds(long second) {
        return Duration.ofSeconds(second).toNanos();
    }

    static Room room() {
        return new Room();
    }

    /** A favourite pressed at 0 s, loaded on the relay over an album and answered. */
    static Room pressed() {
        return loaded(RoomEvent.By.PRESS, RELAY, false);
    }

    static Room loaded(RoomEvent.By by, String address, boolean playing) {
        Room room = room();
        if (by == RoomEvent.By.PRESS) {
            room.pressed(0, true);
        }
        return room.at(0, load(by, address, playing)).answered(0, Delivery.ANSWERED, false);
    }

    static RoomEvent load(RoomEvent.By by, String address, boolean playing) {
        return new RoomEvent.LoadSent(by, KEY, address, address.equals(RELAY) ? Loaded.RELAY : Loaded.DIRECT, ALBUM,
            playing, by == RoomEvent.By.PRESS ? 0 : RoomFacts.NEVER);
    }

    static RoomEvent judged(Cause cause, long since) {
        return new RoomEvent.Judged(cause, seconds(since), KEY, RELAY, Loaded.RELAY, seconds(since));
    }

    static RoomEvent offline(Doing doing) {
        return new RoomEvent.Offline(KEY, RELAY, Loaded.RELAY, doing, NOW);
    }

    static RoomEvent report(String address, Doing doing) {
        return new RoomEvent.Seen(seen(address, doing), nobody(), RoomEvent.From.REPORT, RoomFacts.NEVER);
    }

    static RoomEvent read(String address, Doing doing) {
        return look(seen(address, doing));
    }

    static RoomEvent look(Observation seen) {
        return new RoomEvent.Seen(seen, nobody(), RoomEvent.From.READ, RoomFacts.NEVER);
    }

    static RoomEvent plainPlay(String address) {
        return new RoomEvent.PlainPlay(KEY, address, address.equals(RELAY) ? Loaded.RELAY : Loaded.DIRECT,
            RoomFacts.NEVER);
    }

    static Observation seen(String address, Doing doing) {
        boolean anyRelay = RELAY.equals(address) || OTHER_RELAY.equals(address);
        return new Observation(address, RELAY.equals(address), DIRECT.equals(address), anyRelay, doing);
    }

    static Evidence nobody() {
        return Evidence.none();
    }

    /** A listener that connected since, and is being sent audio. */
    static Evidence listening() {
        return new Evidence(RoomFacts.NEVER, true, true, true, true, true, true, Ended.NONE);
    }

    /** A listener connected since, sent nothing yet. */
    static Evidence joinedOnly() {
        return new Evidence(RoomFacts.NEVER, true, false, false, true, false, false, Ended.NONE);
    }

    /** A listener from before, being sent audio. */
    static Evidence oldListener() {
        return new Evidence(RoomFacts.NEVER, false, false, true, true, true, false, Ended.NONE);
    }

    static Evidence ended(Ended how) {
        return new Evidence(RoomFacts.NEVER, false, false, false, false, false, false, how);
    }

    /** Every reason a debt can be let go for. */
    static java.util.List<Restore.Why> whys() {
        return java.util.List.of(Restore.Why.values());
    }

    /** How a load can end, as often answered as not: null is a send that certainly did not arrive. */
    static java.util.List<Restore.Delivery> outcomes() {
        java.util.List<Restore.Delivery> all = new java.util.ArrayList<>(java.util.List.of(Restore.Delivery.values()));
        all.addAll(java.util.Collections.nCopies(Restore.Delivery.values().length, Restore.Delivery.ANSWERED));
        all.add(null);
        return all;
    }

    /** What a speaker shows: the relay's address more often than the others, in any state. */
    static Restore.Observation look(java.util.Random random) {
        java.util.List<String> addresses = java.util.List.of(RELAY, RELAY, RELAY, DIRECT, ALBUM, "",
            "x-rincon:192.0.2.1");
        return seen(addresses.get(random.nextInt(addresses.size())),
            Restore.Doing.values()[random.nextInt(Restore.Doing.values().length)]);
    }

    /** Evidence of every kind, counted from up to 5 s ago. */
    static Restore.Evidence counted(java.util.Random random, long second) {
        return new Restore.Evidence(seconds(second - random.nextInt(6)), random.nextBoolean(), random.nextBoolean(),
            random.nextBoolean(), random.nextBoolean(), random.nextBoolean(), random.nextBoolean(),
            Restore.Ended.values()[random.nextInt(Restore.Ended.values().length)]);
    }
}
