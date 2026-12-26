package org.gregochr.home.sonos.upnp;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.AppleMusic;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Plays a music service's item on a coordinator, replacing its queue (docs/STEP-12.md section 3). The item is added at
 * the end of the queue, the queue is loaded, the first added track is sought and played, and only then are the tracks
 * before it removed, so a refusal leaves what was playing and a failure part-way leaves the old tracks. The play mode
 * is not changed. Nothing is logged of the item.
 */
final class ItemPlays {

    private static final Logger LOG = LoggerFactory.getLogger(ItemPlays.class);

    private final SonosCalls calls;

    ItemPlays(SonosCalls calls) {
        this.calls = calls;
    }

    CallResult<Void> play(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines, Deadlines deadlines) {
        AppleMusic.Entry entry = AppleMusic.entry(target.item());
        String queue = "x-rincon-queue:" + coordinator.uuid() + "#0";
        CallResult<Integer> added = calls.addItemToQueue(coordinator, entry.uri(),
            DidlWriter.item(entry, target.title()), addDeadlines.next());
        return added.flatMap(first -> calls.setUri(coordinator, queue, "", deadlines.next())
            .flatMap(loaded -> calls.seek(coordinator, first, deadlines.next()))
            .flatMap(sought -> calls.play(coordinator, deadlines.next()))
            .map(started -> {
                clearBefore(coordinator, first, deadlines);
                return null;
            }));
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
        CallResult<Void> removed = calls.removeTracks(coordinator, 1, first - 1, deadline);
        if (!(removed instanceof CallResult.Ok<Void>)) {
            LOG.warn("An item's earlier tracks were not cleared player={} result={}", coordinator.hashed(),
                removed.kind());
        }
    }
}
