package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;

/** One thing learned of a room, which changes its {@link RoomFacts}. */
sealed interface RoomEvent {

    /** Who sends a load. */
    enum By { PRESS, MOVE, RESTORE }

    /** A press here: music, or silence; for silence whether it reached the speaker. */
    record Press(boolean music, boolean ran) implements RoomEvent {
    }

    /** A command for the group waits to run, or none does. */
    record Waiting(boolean is) implements RoomEvent {
    }

    /** A stop seen is being judged, or none is. */
    record Judging(boolean is) implements RoomEvent {
    }

    /** A load with Play goes out. */
    record LoadSent(By by, String key, String address, Loaded loaded, String replaced,
                    boolean replacedPlaying) implements RoomEvent {
    }

    /**
     * How the load ended: {@code how} is null if it certainly never reached the speaker; {@code failed} says the
     * speaker is known to have refused it, when only the sender's own back-off is waited.
     */
    record Answered(Delivery how, boolean failed) implements RoomEvent {
    }

    /** A plain play, next or previous ran on a room holding this address. */
    record PlainPlay(String key, String address, Loaded loaded) implements RoomEvent {
    }

    /** The speaker reports; {@code ours} is a stop that is our own load's. */
    record Report(Observation seen, Evidence heard, boolean ours) implements RoomEvent {
    }

    /** A read of the speaker, answered or not. */
    record Read(Observation seen) implements RoomEvent {
    }

    /** A station is judged failed, a listener lost, or a room found left over; {@code number} is the event's. */
    record Judged(Cause cause, long number, String key, String address, Loaded loaded) implements RoomEvent {
    }

    /** The speaker has gone offline; {@code address} is the station's it last held, or null if it was not ours. */
    record Offline(String key, String address, Loaded loaded, Doing doing) implements RoomEvent {
    }

    /** Shutdown begins; {@code address} is one of this run's that it holds, or null. */
    record Closing(String key, String address, Loaded loaded) implements RoomEvent {
    }

    /** Its group changed; whether it leads this music now. */
    record Regrouped(boolean leads) implements RoomEvent {
    }

    /** The debt of the room that led this music before. */
    record Inherit(RoomFacts from) implements RoomEvent {
    }

    /** The debt ends, decided on a read begun at {@code readAt}. */
    record Left(Restore.Why why, long readAt) implements RoomEvent {
    }

    /** A restore is about to go. */
    record Restoring() implements RoomEvent {
    }
}
