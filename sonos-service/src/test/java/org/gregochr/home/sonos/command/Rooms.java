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

    static final String KEY = "radio";
    static final String RELAY = "relay";
    static final String DIRECT = "direct";
    static final String ALBUM = "album";

    /** Facts, and the clock they were told at. */
    static final class Room {
        private RoomFacts facts = RoomFacts.fresh();

        Room at(long second, RoomEvent event) {
            facts = facts.on(event, seconds(second));
            return this;
        }

        RoomFacts facts() {
            return facts;
        }

        Restore.Owed owed() {
            return facts.owed();
        }

        Restore.Decision decide(long second, Observation seen, Evidence heard) {
            return Restore.decide(facts, seen, heard, seconds(second));
        }
    }

    private Rooms() {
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
            room.at(0, new RoomEvent.Press(true, true));
        }
        return room.at(0, load(by, address, playing))
            .at(0, new RoomEvent.Answered(Delivery.ANSWERED, false));
    }

    static RoomEvent load(RoomEvent.By by, String address, boolean playing) {
        return new RoomEvent.LoadSent(by, KEY, address, address.equals(RELAY) ? Loaded.RELAY : Loaded.DIRECT, ALBUM,
            playing);
    }

    static RoomEvent judged(Cause cause, long number) {
        return new RoomEvent.Judged(cause, number, KEY, RELAY, Loaded.RELAY);
    }

    static RoomEvent offline(Doing doing) {
        return new RoomEvent.Offline(KEY, RELAY, Loaded.RELAY, doing);
    }

    static RoomEvent report(String address, Doing doing) {
        return new RoomEvent.Report(seen(address, doing), nobody(), false);
    }

    static RoomEvent report(String address, Doing doing, Evidence heard) {
        return new RoomEvent.Report(seen(address, doing), heard, false);
    }

    static Observation seen(String address, Doing doing) {
        return new Observation(address, RELAY.equals(address), DIRECT.equals(address), doing);
    }

    static Evidence nobody() {
        return Evidence.none();
    }

    /** A listener that connected since, and is being sent audio. */
    static Evidence listening() {
        return new Evidence(true, true, true, true, true, true, Ended.NONE);
    }

    /** A listener connected since, sent nothing yet. */
    static Evidence joinedOnly() {
        return new Evidence(true, false, false, true, false, false, Ended.NONE);
    }

    /** A listener from before, being sent audio. */
    static Evidence oldListener() {
        return new Evidence(false, false, true, true, true, false, Ended.NONE);
    }

    static Evidence ended(Ended how) {
        return new Evidence(false, false, false, false, false, false, how);
    }
}
