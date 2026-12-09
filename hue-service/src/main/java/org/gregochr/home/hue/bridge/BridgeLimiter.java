package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The one FIFO limiter for the whole bridge (PLAN 6.2). It spaces calls: it keeps the earliest time the next call
 * may go, and sending a call moves that time on by the call's own cost, so an idle bridge allows no burst. Callers
 * are served strictly in the order they took a ticket.
 *
 * <p>That time is a reading of the monotonic ticker, so a step of the wall clock neither opens a burst nor stalls
 * the line. The limiter starts at the reading it was made at (the bridge has just been idle), never at a fixed zero,
 * which is a real reading on a ticker that may start anywhere. Readings are compared as differences, so a ticker
 * that wraps still orders correctly.
 */
public final class BridgeLimiter {

    /** How long a group call holds the next call back. */
    public static final Duration GROUP_SPACING = Duration.ofSeconds(1);

    /** How long a light call holds the next call back. */
    public static final Duration LIGHT_SPACING = Duration.ofMillis(100);

    private final LongSupplier ticker;
    private final Waiter waiter;
    private final long groupSpacingNanos;
    private final long lightSpacingNanos;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition changed = lock.newCondition();
    private final Deque<Object> line = new ArrayDeque<>();
    private long nextAllowed;

    /**
     * Creates a limiter with the bridge's real spacings: 1 s after a group call and 100 ms after a light call.
     *
     * @param ticker the monotonic ticker
     * @param waiter how callers wait
     * @return a limiter
     */
    public static BridgeLimiter standard(LongSupplier ticker, Waiter waiter) {
        return new BridgeLimiter(ticker, waiter, GROUP_SPACING, LIGHT_SPACING);
    }

    /**
     * Creates a limiter.
     *
     * @param ticker the monotonic ticker
     * @param waiter how callers wait
     * @param groupSpacing the time after a group call before the next call of any kind
     * @param lightSpacing the time after a light call before the next call of any kind
     */
    public BridgeLimiter(LongSupplier ticker, Waiter waiter, Duration groupSpacing, Duration lightSpacing) {
        this.ticker = Objects.requireNonNull(ticker, "ticker");
        this.waiter = Objects.requireNonNull(waiter, "waiter");
        this.groupSpacingNanos = Ticker.nanos(Objects.requireNonNull(groupSpacing, "groupSpacing"));
        this.lightSpacingNanos = Ticker.nanos(Objects.requireNonNull(lightSpacing, "lightSpacing"));
        this.nextAllowed = ticker.getAsLong();
    }

    /**
     * Whether this limiter measures its spacing on the given ticker, by identity. A client and its limiter must share
     * one ticker, because deadlines on different tickers cannot be compared.
     *
     * @param other the ticker to compare with
     * @return true when it is the very ticker this limiter reads
     */
    boolean isOn(LongSupplier other) {
        return ticker == other;
    }

    /**
     * Waits for this caller's turn and takes it.
     *
     * @param callClass the kind of call about to be made
     * @param deadline when the caller gives up; exclusive, so a deadline that is exactly now has passed
     * @return true when the caller may send its call now; false when the deadline passed first (the caller has
     *     left the line)
     * @throws InterruptedException if the thread is interrupted; the caller has left the line
     * @throws IllegalArgumentException if the deadline is not on the limiter's ticker
     */
    public boolean acquire(CallClass callClass, Deadline deadline) throws InterruptedException {
        if (!deadline.isOn(ticker)) {
            throw new IllegalArgumentException("The deadline is not on the ticker the limiter uses");
        }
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

    private boolean awaitTurn(Object ticket, CallClass callClass, Deadline deadline) throws InterruptedException {
        while (true) {
            long now = ticker.getAsLong();
            if (deadline.tick() - now <= 0) {
                return false;
            }
            boolean first = line.peekFirst() == ticket;
            if (first && now - nextAllowed >= 0) {
                nextAllowed = now + (callClass == CallClass.GROUP ? groupSpacingNanos : lightSpacingNanos);
                return true;
            }
            boolean nextComesFirst = first && nextAllowed - deadline.tick() < 0;
            waiter.awaitUntil(changed, nextComesFirst ? Deadline.at(ticker, nextAllowed) : deadline);
        }
    }
}
