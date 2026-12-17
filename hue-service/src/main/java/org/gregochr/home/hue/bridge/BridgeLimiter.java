package org.gregochr.home.hue.bridge;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;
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
    private volatile int waiting;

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
        return acquireTurn(callClass, deadline).isPresent();
    }

    /**
     * A turn taken at the limiter, which can be given back if the call it was for is never made.
     *
     * @param limiter the limiter the turn was taken at
     * @param next the time the next call may go after this turn
     * @param previous the time the next call could go before this turn was taken
     */
    public record Turn(BridgeLimiter limiter, long next, long previous) {

        /** Gives the turn back, as {@link BridgeLimiter#refund} does. */
        public void giveBack() {
            limiter.refund(this);
        }
    }

    /**
     * Waits for this caller's turn and takes it, like {@link #acquire}, but returns the turn so that a caller that
     * ends up making no call can {@linkplain #refund give it back}.
     *
     * @param callClass the kind of call about to be made
     * @param deadline when the caller gives up; exclusive
     * @return the turn, or empty when the deadline passed first (the caller has left the line)
     * @throws InterruptedException if the thread is interrupted; the caller has left the line
     * @throws IllegalArgumentException if the deadline is not on the limiter's ticker
     */
    public Optional<Turn> acquireTurn(CallClass callClass, Deadline deadline) throws InterruptedException {
        if (!deadline.isOn(ticker)) {
            throw new IllegalArgumentException("The deadline is not on the ticker the limiter uses");
        }
        Object ticket = new Object();
        lock.lock();
        try {
            line.addLast(ticket);
            waiting = line.size();
            return awaitTurn(ticket, callClass, deadline);
        } finally {
            line.remove(ticket);
            waiting = line.size();
            changed.signalAll();
            lock.unlock();
        }
    }

    /**
     * Gives back a turn whose call was never made, so the next caller does not wait out a spacing for nothing. It
     * does so only while no one has taken a turn since: a turn that has been followed by another is spent.
     *
     * @param turn the turn {@link #acquireTurn} returned
     */
    public void refund(Turn turn) {
        lock.lock();
        try {
            if (nextAllowed == turn.next()) {
                nextAllowed = turn.previous();
                changed.signalAll();
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * Whether no caller is waiting in the line. It reads a volatile count that the limiter writes under its own lock,
     * so it never blocks and may be called from the scheduler's shared thread; a stale answer costs at most one slot.
     * A ramp's pacer issues a call only while this is true, so a user command never queues behind a line of ramps.
     *
     * @return true if the line is empty
     */
    public boolean quiet() {
        return waiting == 0;
    }

    private Optional<Turn> awaitTurn(Object ticket, CallClass callClass, Deadline deadline)
            throws InterruptedException {
        while (true) {
            long now = ticker.getAsLong();
            if (deadline.tick() - now <= 0) {
                return Optional.empty();
            }
            boolean first = line.peekFirst() == ticket;
            if (first && now - nextAllowed >= 0) {
                long previous = nextAllowed;
                nextAllowed = now + (callClass == CallClass.GROUP ? groupSpacingNanos : lightSpacingNanos);
                return Optional.of(new Turn(this, nextAllowed, previous));
            }
            boolean nextComesFirst = first && nextAllowed - deadline.tick() < 0;
            waiter.awaitUntil(changed, nextComesFirst ? Deadline.at(ticker, nextAllowed) : deadline);
        }
    }
}
