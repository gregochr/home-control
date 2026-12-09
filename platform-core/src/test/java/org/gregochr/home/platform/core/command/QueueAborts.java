package org.gregochr.home.platform.core.command;

import org.gregochr.home.platform.core.time.Deadline;

/** Aborts a harness's queue the way shutdown does, for tests of the abort itself. */
final class QueueAborts {

    private QueueAborts() {
    }

    /** Aborts a room with the full abort budget on the harness clock's ticker, which no test moves on its own. */
    static void abort(QueueHarness h, String room) {
        h.queues.queueFor(QueueHarness.room(room)).orElseThrow()
            .abort(Deadline.after(h.clock.ticker(), CommandQueues.ABORT_BUDGET));
    }
}
