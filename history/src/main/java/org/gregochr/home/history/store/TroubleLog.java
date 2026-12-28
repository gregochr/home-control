package org.gregochr.home.history.store;

import java.time.Duration;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** One line when trouble starts, one an hour while it lasts, one when it ends. Never a message of the database. */
final class TroubleLog {

    private static final Logger LOG = LoggerFactory.getLogger(TroubleLog.class);
    private static final Duration AGAIN = Duration.ofHours(1);

    private final LongSupplier ticker;
    private Trouble current;
    private Deadline next;

    TroubleLog(LongSupplier ticker) {
        this.ticker = ticker;
    }

    synchronized void failed(StoreException failure) {
        if (failure.trouble() != current || next.hasPassed()) {
            current = failure.trouble();
            next = Deadline.after(ticker, AGAIN);
            LOG.warn("{}", failure.getMessage());
        }
    }

    synchronized void worked() {
        if (current != null) {
            LOG.warn("history store: {} has ended", current.wire());
            current = null;
        }
    }
}
