package org.gregochr.home.history.store;

/**
 * An event of a run that no snapshot was stored of. The follower hands none over before the run's snapshot, so the
 * file and the follower disagree: it is the caller's event that cannot be taken, not the disk's fault.
 */
public final class OutOfOrder extends IllegalStateException {

    private static final long serialVersionUID = 1L;

    OutOfOrder() {
        super("An event arrived before a snapshot of its epoch");
    }
}
