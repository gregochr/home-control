package org.gregochr.home.platform.core.testing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Ticker;

/** A {@link Clock} that only moves when a test says so. It is thread-safe. */
public final class ManualClock extends Clock {

    /** The instant a clock starts at unless a test says otherwise: 2026-12-05T10:00:00Z. */
    public static final Instant DEFAULT_START = Instant.parse("2026-12-05T10:00:00Z");

    private final AtomicReference<Instant> now;
    private final AtomicReference<Runnable> beforeAdvance = new AtomicReference<>();
    private final AtomicReference<LongSupplier> separate = new AtomicReference<>();

    /** Creates a clock at {@link #DEFAULT_START}. */
    public ManualClock() {
        this(DEFAULT_START);
    }

    /**
     * Creates a clock.
     *
     * @param start the first instant it reports
     */
    public ManualClock(Instant start) {
        this.now = new AtomicReference<>(start);
    }

    /**
     * Moves the clock forward.
     *
     * @param amount how far; never negative
     */
    public void advance(Duration amount) {
        if (amount.isNegative()) {
            throw new IllegalArgumentException("A clock does not run backwards: " + amount);
        }
        Runnable hook = beforeAdvance.getAndSet(null);
        if (hook != null) {
            hook.run();
        }
        now.updateAndGet(current -> current.plus(amount));
    }

    /**
     * Runs a hook once, at the start of the next {@link #advance(Duration)}, before the clock moves: a test uses it
     * to make another thread act at an exact point inside an advance.
     *
     * @param hook what to run, on the thread that advances
     */
    public void beforeNextAdvance(Runnable hook) {
        beforeAdvance.set(hook);
    }

    /**
     * Steps the clock to an instant, forwards or backwards, the way an NTP step or a manual change would. Only
     * wall-clock readings move: a ticker that a test keeps separately does not.
     *
     * @param instant where the clock reads from now on
     */
    public void jumpTo(Instant instant) {
        now.set(instant);
    }

    /**
     * Returns the ticker that follows this clock (what the platform uses by default for a clock that is not the
     * system clock).
     *
     * @return a ticker whose readings move with {@link #advance} and {@link #jumpTo}
     */
    public LongSupplier ticker() {
        LongSupplier following = Ticker.forClock(this);
        return () -> {
            LongSupplier own = separate.get();
            return own != null ? own.getAsLong() : following.getAsLong();
        };
    }

    /**
     * Gives every ticker made by {@link #ticker()}, including those made earlier, a source of its own from now
     * on, so a test can step this wall clock either way while the ticker advances normally.
     *
     * @param ticker the monotonic source to use instead of following the clock
     */
    public void tickWith(LongSupplier ticker) {
        separate.set(ticker);
    }

    @Override
    public Instant instant() {
        return now.get();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
