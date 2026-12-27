package org.gregochr.home.sonos.upnp;

import java.security.SecureRandom;
import java.util.Optional;
import java.util.function.IntUnaryOperator;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Shuffle;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays a music service's item on a coordinator, replacing its queue (docs/STEP-12.md sections 3 and 5). The item is
 * added at the end of the queue, the queue is loaded, one of the added tracks is sought and played, and only then are
 * the tracks before them removed, so a refusal leaves what was playing and a failure part-way leaves the old tracks.
 * Nothing is logged of the item.
 *
 * <p>The play mode is read and set only when the play asks for shuffle one way or the other, between the loading and
 * the seek. A speaker that answers either call with a refusal or with something unreadable is logged and the item is
 * played all the same; a speaker that does not answer fails the play, as at any other step. With shuffle asked on the
 * track sought is a random one of those added, whatever became of the mode; otherwise it is the first.
 *
 * <p>Probe 12.0 saw the removal of the earlier tracks leave the playing one alone, from radio and from a playing
 * queue. It also saw, with shuffle on, that a queue takes a play mode as soon as it is loaded, that a seek to a track
 * number goes to that place in the queue's own order, and that the removal leaves the same track playing under its
 * new number.
 */
final class ItemPlays {

    private static final Logger LOG = LoggerFactory.getLogger(ItemPlays.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /** Chooses, from 0 to one less than the number given, which added track a shuffled play starts on. */
    static final IntUnaryOperator RANDOM_TRACK = RANDOM::nextInt;

    private final SonosCalls calls;
    private final ItemQueueCalls queueCalls;
    private final IntUnaryOperator chooser;

    ItemPlays(SonosCalls calls, ItemQueueCalls queueCalls, IntUnaryOperator chooser) {
        this.calls = calls;
        this.queueCalls = queueCalls;
        this.chooser = chooser;
    }

    CallResult<Void> play(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines, Deadlines deadlines) {
        SpeakerItem entry = SpeakerItem.of(target.item());
        String queue = "x-rincon-queue:" + coordinator.uuid() + "#0";
        CallResult<AddedTracks> added = queueCalls.add(coordinator, entry.uri(),
            DidlWriter.item(entry, target.title()), addDeadlines.next());
        return added.flatMap(tracks -> calls.setUri(coordinator, queue, "", deadlines.next())
            .flatMap(loaded -> shuffle(coordinator, target.shuffle(), deadlines))
            .flatMap(set -> calls.seek(coordinator, start(tracks, target.shuffle()), deadlines.next()))
            .flatMap(sought -> calls.play(coordinator, deadlines.next()))
            .map(started -> {
                clearBefore(coordinator, tracks.first(), deadlines);
                return null;
            }));
    }

    private int start(AddedTracks tracks, Shuffle asked) {
        return asked == Shuffle.ON ? tracks.first() + chooser.applyAsInt(tracks.count()) : tracks.first();
    }

    private CallResult<Void> shuffle(PlayerId coordinator, Shuffle asked, Deadlines deadlines) {
        if (asked == Shuffle.LEFT_ALONE) {
            return new CallResult.Ok<>(null);
        }
        CallResult<Void> result = queueCalls.playMode(coordinator, deadlines.next())
            .flatMap(name -> change(coordinator, PlayMode.of(name), asked == Shuffle.ON, deadlines));
        // The speaker answered, so it is there to play on: only the mode is given up.
        if (result instanceof CallResult.Refused<Void> || result instanceof CallResult.BadAnswer<Void>) {
            LOG.warn("An item plays without its shuffle being set player={} result={}", coordinator.hashed(),
                result.kind());
            return new CallResult.Ok<>(null);
        }
        return result;
    }

    private CallResult<Void> change(PlayerId coordinator, Optional<PlayMode> current, boolean wanted,
                                    Deadlines deadlines) {
        if (current.isEmpty()) {
            LOG.warn("An unknown play mode is left as it is player={}", coordinator.hashed());
            return new CallResult.Ok<>(null);
        }
        PlayMode next = current.get().withShuffle(wanted);
        return next == current.get()
            ? new CallResult.Ok<>(null) : queueCalls.setPlayMode(coordinator, next, deadlines.next());
    }

    /** Removes the tracks before the first added one; the music is playing, so a failure is only logged. */
    private void clearBefore(PlayerId coordinator, int first, Deadlines deadlines) {
        if (first <= 1) {
            return;
        }
        Deadline deadline = deadlines.next();
        if (deadline.hasPassed()) {
            LOG.warn("The command ran out of time before an item's earlier tracks were cleared player={}",
                coordinator.hashed());
            return;
        }
        CallResult<Void> removed = queueCalls.removeTracks(coordinator, 1, first - 1, deadline);
        if (!(removed instanceof CallResult.Ok<Void>)) {
            LOG.warn("An item's earlier tracks were not cleared player={} result={}", coordinator.hashed(),
                removed.kind());
        }
    }
}
