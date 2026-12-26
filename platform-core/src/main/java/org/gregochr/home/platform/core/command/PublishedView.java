package org.gregochr.home.platform.core.command;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What a queue publishes for lock-free readers, and whether it has been abandoned, as one atomic reference. When
 * shutdown gives up on a stuck queue lock it swaps in {@link QueueView#ABANDONED} and settles exactly the view it
 * took; a lock holder that resumes later can never publish over that, so every accepted command is either in the
 * snapshot the fallback settled or still held by its holder, which then settles it.
 */
final class PublishedView {

    private final AtomicReference<QueueView> view = new AtomicReference<>(QueueView.EMPTY);

    /**
     * What was published when the queue was abandoned; empty until then. Written before the sentinel. A command in it
     * counts only until its outcome is recorded ({@link QueueView#over}).
     */
    private volatile QueueView dropped = QueueView.EMPTY;

    /**
     * Publishes the queue's contents unless the queue was abandoned.
     *
     * @param running the running command, or null
     * @param queued the queued commands, oldest first
     * @param points the ramp's queued points, oldest first
     * @param ramp the installed ramp, or null
     * @param cancelled the queued ramp commands cancelled while they waited, with the outcome each must end as
     * @return true if the queue was abandoned, so nothing was published
     */
    boolean publish(RunningCommand running, List<QueuedCommand> queued, List<QueuedCommand> points, RampView ramp,
            Map<CommandId, Outcome.Cancelled> cancelled) {
        QueueView next = new QueueView(running, List.copyOf(queued), List.copyOf(points), ramp,
            Map.copyOf(cancelled));
        return view.updateAndGet(seen -> seen == QueueView.ABANDONED ? seen : next) == QueueView.ABANDONED;
    }

    /**
     * Abandons the queue for good.
     *
     * @return the view that was published, which the caller settles
     */
    QueueView abandon() {
        return view.getAndUpdate(seen -> {
            // A retry assigns again, so what stays is the view the sentinel replaced.
            dropped = seen;
            return QueueView.ABANDONED;
        });
    }

    /** What the queue showed when it was abandoned, or an empty view. */
    QueueView dropped() {
        return dropped;
    }

    boolean abandoned() {
        return view.get() == QueueView.ABANDONED;
    }

    QueueView read() {
        return view.get();
    }
}
