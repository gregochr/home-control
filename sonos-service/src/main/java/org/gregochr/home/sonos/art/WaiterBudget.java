package org.gregochr.home.sonos.art;

/**
 * The one admission budget for every request that blocks on something another request holds: a follower waiting for
 * the leader's fetch, and a request waiting for a fetch slot. At most {@code cap} wait in all, whatever the kind and
 * whatever the speaker or key; a request that would be the next one is told {@code busy} instead. A permit taken by
 * {@link #tryEnter} must be given back with {@link #leave} of the same kind, in a {@code finally}.
 */
final class WaiterBudget {

    /** What a waiter waits for. */
    enum Kind {
        /** A request that follows a fetch another request leads. */
        FOLLOWER,
        /** A request that waits for a fetch slot. */
        SLOT
    }

    private final int cap;
    private int followers;
    private int slots;

    WaiterBudget(int cap) {
        this.cap = cap;
    }

    /**
     * Takes a permit if fewer than the cap are held.
     *
     * @param kind what the caller will wait for
     * @return true if it may wait, false if the budget is spent
     */
    synchronized boolean tryEnter(Kind kind) {
        if (followers + slots >= cap) {
            return false;
        }
        if (kind == Kind.FOLLOWER) {
            followers++;
        } else {
            slots++;
        }
        return true;
    }

    /**
     * Gives a permit back.
     *
     * @param kind the kind it was taken for
     */
    synchronized void leave(Kind kind) {
        if (kind == Kind.FOLLOWER) {
            followers--;
        } else {
            slots--;
        }
    }

    /**
     * How many followers wait. A test hook.
     *
     * @return the number
     */
    synchronized int followers() {
        return followers;
    }

    /**
     * How many requests wait for a slot. A test hook.
     *
     * @return the number
     */
    synchronized int slots() {
        return slots;
    }
}
