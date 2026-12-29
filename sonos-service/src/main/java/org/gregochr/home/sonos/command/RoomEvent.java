package org.gregochr.home.sonos.command;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;

/**
 * One thing learned of a room, which changes its {@link RoomFacts}. It is told as a {@link Told}: with the moment it
 * happened and the number its source gave it. Addresses are in their one normal form (RelayUris.normal), made where
 * they enter.
 */
sealed interface RoomEvent {

    /** Who sends a load. */
    enum By { PRESS, MOVE, RESTORE }

    /** What a command did to the speaker when it ran. */
    enum Did { PAUSED, PLAYED, NOTHING }

    /**
     * A press here, told when it is accepted or refused: music, or silence. For play-or-pause, the opposite of what
     * was shown, until its run says what it did. {@code sounding} says a plain play found the room with sound, when
     * it is heard at the press (a play of something loaded is not). Its number is the press's.
     * {@code playOrPause} says it was a toggle, the only press that can have done nothing.
     */
    record Press(boolean music, boolean sounding, boolean playOrPause) implements RoomEvent {
    }

    /** The command of the press numbered {@code press} ran, and did this; told only if it reached the speaker. */
    record PressRan(long press, Did did) implements RoomEvent {
    }

    /** A command for the group is accepted and not run ({@code is}), or one of them has been. */
    record Waiting(boolean is) implements RoomEvent {
    }

    /** A stop seen is being judged, or none is. */
    record Judging(boolean is) implements RoomEvent {
    }

    /** A load with Play goes out; its number is the load's. {@code pressedAt} is its press's time, else NEVER. *
     * <p>A restore says when the read it was decided on began: it is the restore of the debt that was open then, only
     * while that debt has not been renewed since, and it never makes one. {@code replacedNothing} is not the
     * sender's to say: the {@link Memory} sets it on a load whose answer says the speaker refused the address.
     */
    record LoadSent(By by, String key, String address, Loaded loaded, String replaced, boolean replacedPlaying,
                    long pressedAt, long readAt, boolean replacedNothing) implements RoomEvent {

        /** A load as it goes out. */
        LoadSent(By by, String key, String address, Loaded loaded, String replaced, boolean replacedPlaying,
                 long pressedAt, long readAt) {
            this(by, key, address, loaded, replaced, replacedPlaying, pressedAt, readAt, false);
        }

        /** The same load, known not to have changed what the speaker holds. */
        LoadSent replacingNothing() {
            return new LoadSent(by, key, address, loaded, replaced, replacedPlaying, pressedAt, readAt, true);
        }

        /** A load that is no restore: it was decided on no read. */
        LoadSent(By by, String key, String address, Loaded loaded, String replaced, boolean replacedPlaying,
                 long pressedAt) {
            this(by, key, address, loaded, replaced, replacedPlaying, pressedAt, 0);
        }
    }

    /**
     * How the load numbered {@code load} ended: {@code how} is null if it certainly never reached the speaker, when
     * the {@link Memory} takes the load out as though it had never been sent;
     * {@code failed} says the speaker is known to have refused it, when only the sender's own back-off is waited;
     * {@code replacedNothing} that it refused the address itself, so that it still holds what it held. One refused at
     * its Play has changed the address.
     */
    record Answered(long load, Delivery how, boolean failed, boolean replacedNothing) implements RoomEvent {

        /** An answer that says nothing of the address having stayed. */
        Answered(long load, Delivery how, boolean failed) {
            this(load, how, failed, false);
        }
    }

    /** A plain play, next or previous goes out to a room holding this address; its number is the load's. */
    record PlainPlay(String key, String address, Loaded loaded, long pressedAt) implements RoomEvent {
    }

    /**
     * The service's own quiet swap goes out: the station's own address for the relay's, without Play. Every address
     * sent without an answer is used up, and the stop it brings is ours.
     */
    record QuietSwap() implements RoomEvent {
    }

    /** A play of something that makes no debt (an album, a playlist, a stream) went out. */
    record OtherPlayed() implements RoomEvent {
    }

    /** How a speaker is seen: it reports, or it is read. */
    enum From { REPORT, READ }

    /**
     * The speaker is seen: what it says, however it was asked (section 12). Its number is the notify's or the read's;
     * a read's Mark is taken when it begins, so that what is told while it runs comes after it. {@code heard} was
     * counted as it was seen. {@code subscribed} is when the subscription was made, if this is a new one's first report
     * (a state and no change), else {@link RoomFacts#NEVER}.
     */
    record Seen(Observation seen, Evidence heard, From from, long subscribed) implements RoomEvent {

        /** Whether this is a new subscription's first report. */
        boolean first() {
            return subscribed != RoomFacts.NEVER;
        }

    }

    /** Audio began to reach a listener of a room that says it plays. */
    record SoundBegins(Observation seen, Evidence heard) implements RoomEvent {
    }

    /**
     * A station is judged failed, a listener lost, or a room found left over. The Told's mark is when it was judged and
     * its number this cause's own; {@code since} is when the thing judged happened. {@code sound} here, and on
     * {@link Offline} and {@link Closing}, is when the room last had sound as whoever tells it knows, or NEVER: on the
     * relay's address when audio from the station was last sent to a listener of the room; on the station's own, this
     * event's time if it was last seen PLAYING there and the station is not judged failed, else when it was seen so.
     */
    record Judged(Cause cause, long since, String key, String address, Loaded loaded, long sound)
            implements RoomEvent {
    }

    /** The speaker has gone offline; {@code address} is the station's it last held, or null if it was not ours. */
    record Offline(String key, String address, Loaded loaded, Doing doing, long sound) implements RoomEvent {
    }

    /** Shutdown begins; {@code address} is one of this run's that it holds, or null. */
    record Closing(String key, String address, Loaded loaded, long sound) implements RoomEvent {
    }

    /** Its group changed; whether it leads this music now. */
    record Regrouped(boolean leads) implements RoomEvent {
    }

    /** It takes over from the room that led this music before (handled by {@link Memory}, which has both). */
    record Inherit(String from) implements RoomEvent {
    }

    /** It joined the group led by {@code leader}, and takes over that group's record (handled by {@link Memory}). */
    record Joined(String leader) implements RoomEvent {
    }

    /**
     * The debt is let go, decided on a read begun at {@code readAt}. It holds only for the debt it was decided on, the
     * one of this number, cause, {@code from} and count of tries: where news stamped earlier changes that debt, this is
     * nothing, and so is the silence it would have written.
     */
    record Left(Restore.Why why, long debt, Restore.Cause cause, long from, int tries, long readAt)
            implements RoomEvent {

        /** Lets go of this debt. */
        static Left of(Restore.Why why, Restore.Owed debt, long readAt) {
            return new Left(why, debt.number(), debt.cause(), debt.from(), debt.tries(), readAt);
        }

        /** Whether this is the debt it was decided on. */
        boolean decidedOn(Restore.Owed open) {
            return open.number() == debt && open.cause() == cause && open.from() == from && open.tries() == tries;
        }
    }
}
