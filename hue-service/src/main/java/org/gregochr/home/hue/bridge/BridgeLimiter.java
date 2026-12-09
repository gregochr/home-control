package org.gregochr.home.hue.bridge;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The one FIFO limiter for the whole bridge (PLAN 6.2). It spaces calls: it keeps the earliest time the next call
 * may go, and sending a call moves that time on by the call's own cost, so an idle bridge allows no burst. Callers
 * are served strictly in the order they took a ticket.
 */
public final class BridgeLimiter {

    /** How long a group call holds the next call back. */
    public static final Duration GROUP_SPACING = Duration.ofSeconds(1);

    /** How long a light call holds the next call back. */
    public static final Duration LIGHT_SPACING = Duration.ofMillis(100);

    private final Clock clock;
    private final Waiter waiter;
    private final Duration groupSpacing;
    private final Duration lightSpacing;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Deque<Object> line = new ArrayDeque<>();
    private Instant nextAllowed = Instant.EPOCH;

    /**
     * Creates a limiter with the bridge's real spacings: 1 s after a group call and 100 ms after a light call.
     *
     * @param clock the clock
     * @param waiter how callers wait
     * @return a limiter
     */
    public static BridgeLimiter standard(Clock clock, Waiter waiter) {
        return new BridgeLimiter(clock, waiter, GROUP_SPACING, LIGHT_SPACING);
    }

    /**
     * Creates a limiter.
     *
     * @param clock the clock
     * @param waiter how callers wait
     * @param groupSpacing the time after a group call before the next call of any kind
     * @param lightSpacing the time after a light call before the next call of any kind
     */
    public BridgeLimiter(Clock clock, Waiter waiter, Duration groupSpacing, Duration lightSpacing) {
        this.clock = Objects.requireNonNull(clock, "clock");
        this.waiter = Objects.requireNonNull(waiter, "waiter");
        this.groupSpacing = Objects.requireNonNull(groupSpacing, "groupSpacing");
        this.lightSpacing = Objects.requireNonNull(lightSpacing, "lightSpacing");
    }

    /**
     * Waits for this caller's turn and takes it.
     *
     * @param callClass the kind of call about to be made
     * @param deadline when the caller gives up
     * @return true when the caller may send its call now; false when the deadline passed first (the caller has
     *     left the line)
     * @throws InterruptedException if the thread is interrupted; the caller has left the line
     */
    public boolean acquire(CallClass callClass, Instant deadline) throws InterruptedException {
        Object ticket = new Object();
        lock.lock();
        try {
            line.addLast(ticket);
            return awaitTurn(ticket, callClass, deadline);
        } finally {
            line.remove(ticket);
            changed.signalAll();
            lock.unlock();
        }
    }

    private boolean awaitTurn(Object ticket, CallClass callClass, Instant deadline) throws InterruptedException {
        while (true) {
            Instant now = clock.instant();
            if (!now.isBefore(deadline)) {
                return false;
            }
            boolean first = line.peekFirst() == ticket;
            if (first && !now.isBefore(nextAllowed)) {
                nextAllowed = now.plus(callClass == CallClass.GROUP ? groupSpacing : lightSpacing);
                return true;
            }
            Instant wake = first && nextAllowed.isBefore(deadline) ? nextAllowed : deadline;
            waiter.awaitUntil(changed, Deadline.untilWallClock(clock, wake));
        }
    }
}
