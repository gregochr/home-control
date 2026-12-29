package org.gregochr.home.history.store;

import java.time.Duration;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One line when a trouble starts, one an hour while it lasts, one when it ends. It ends when each write that failed
 * with it has itself worked: a probe or another stream's write does not say that. Never a message of the database.
 */
final class TroubleLog {

    private static final Logger LOG = LoggerFactory.getLogger(TroubleLog.class);
    private static final Duration AGAIN = Duration.ofHours(1);

    private final LongSupplier ticker;
    private final Map<String, Trouble> failing = new HashMap<>();
    private final Set<String> refused = new HashSet<>();
    private final Set<String> disagreeing = new HashSet<>();
    private final Map<Trouble, Deadline> next = new EnumMap<>(Trouble.class);

    TroubleLog(LongSupplier ticker) {
        this.ticker = ticker;
    }

    synchronized void failed(String write, StoreException failure) {
        Trouble trouble = failure.trouble();
        Trouble before = failing.put(write, trouble);
        Deadline due = next.get(trouble);
        if (due == null || due.hasPassed()) {
            next.put(trouble, Deadline.after(ticker, AGAIN));
            LOG.warn("{}", failure.getMessage());
        }
        ended(before);
    }

    /** A snapshot that cannot be read at all: said once, until one of the service is stored again. */
    synchronized void refused(String service) {
        if (refused.add(service)) {
            LOG.warn("history store: a snapshot of {} cannot be read", service);
        }
    }

    /**
     * A line of its own: the file and the follower disagree, which no trouble of the disk explains. Said once, until
     * something of the service is stored again, as every event until the next snapshot would say it.
     */
    synchronized void outOfOrder(String service, long seq) {
        if (disagreeing.add(service)) {
            LOG.warn("history store: event {} of {} has no snapshot of its epoch; the file and the follower disagree",
                seq, service);
        }
    }

    synchronized void agreed(String service) {
        disagreeing.remove(service);
    }

    synchronized void taken(String service) {
        refused.remove(service);
    }

    synchronized void worked(String write) {
        ended(failing.remove(write));
    }

    private void ended(Trouble trouble) {
        if (trouble != null && !failing.containsValue(trouble)) {
            // it was noted as due again when it first failed, and only this forgets that
            next.remove(trouble);
            LOG.warn("history store: {} has ended", trouble.wire());
        }
    }
}
