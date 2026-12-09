package org.gregochr.home.platform.core.time;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.function.LongSupplier;

/**
 * A moment on a monotonic {@link LongSupplier ticker}, with the ticker it is measured on: the single way the platform
 * says "by when". Passing a deadline down keeps the time that is left honest, so a caller that retries with the same
 * deadline gets only what remains, where a {@link Duration} would give the retry the whole budget again. A step of
 * the wall clock changes nothing, because nothing here reads it.
 *
 * <p>Only {@link #after}, {@link #at} and {@link #untilWallClock} take a ticker (or a clock to get one from); every
 * other deadline is derived from one and carries it. Differences are always taken as {@code a - b}, never compared
 * with {@code <}, so a ticker that wraps (it may start anywhere in the range of a {@code long}) still orders
 * correctly. Offsets from "now" are held within &plusmn;{@code Long.MAX_VALUE / 2} (about 146 years), so that a
 * difference cannot overflow either.
 *
 * <p><b>One read per decision.</b> {@link #remaining()}, {@link #remainingNanos()}, {@link #hasPassed()} and the
 * derived operations each read the ticker. A caller that needs both the sign and the length of the time left reads
 * {@code remaining()} once and uses that value.
 *
 * <p>A deadline has no {@code equals} or {@code hashCode}: it is a reading on a ticker, and two readings of "the
 * same" moment on tickers that are not the same instance mean nothing. {@link #toString()} shows the tick without
 * reading the ticker.
 */
public final class Deadline {

    private static final long HALF = Long.MAX_VALUE / 2;

    private final LongSupplier ticker;
    private final long tick;

    private Deadline(LongSupplier ticker, long tick) {
        this.ticker = ticker;
        this.tick = tick;
    }

    /**
     * Returns the deadline that is {@code length} from now on a ticker. A length that is too long to add (more than
     * about 146 years either way) saturates, rather than overflowing.
     *
     * @param ticker the monotonic source
     * @param length how long from now; negative for a deadline already past
     * @return the deadline
     * @throws NullPointerException if the ticker or the length is null
     */
    public static Deadline after(LongSupplier ticker, Duration length) {
        Objects.requireNonNull(ticker, "ticker");
        Objects.requireNonNull(length, "length");
        return new Deadline(ticker, ticker.getAsLong() + Ticker.nanos(length));
    }

    /**
     * Returns the deadline at a given reading of a ticker, for a caller that already holds one (an
     * {@code ExecutionContext}'s frozen deadline).
     *
     * @param ticker the monotonic source
     * @param tick the reading, in nanoseconds, at which the deadline falls
     * @return the deadline
     * @throws NullPointerException if the ticker is null
     */
    public static Deadline at(LongSupplier ticker, long tick) {
        return new Deadline(Objects.requireNonNull(ticker, "ticker"), tick);
    }

    /**
     * Returns the deadline for a wall-clock moment, on the ticker that goes with the clock
     * ({@link Ticker#forClock(Clock)}). It is the bridge for code that still holds an {@link Instant}.
     *
     * <p>For the system clock the length is taken from the clock once and added to the system ticker. For any other
     * clock the ticker follows the clock, so its reading at {@code until} is known without reading the clock at all:
     * the deadline is exactly {@code until} in epoch nanoseconds, whatever the clock does meanwhile.
     *
     * @param clock the platform's clock
     * @param until the wall-clock moment
     * @return the deadline
     */
    public static Deadline untilWallClock(Clock clock, Instant until) {
        LongSupplier ticker = Ticker.forClock(clock);
        if (ticker == Ticker.system()) {
            return after(ticker, Duration.between(clock.instant(), until));
        }
        return new Deadline(ticker, Ticker.epochNanos(until));
    }

    /**
     * Says whether this deadline is measured on the given ticker instance.
     *
     * @param other a ticker
     * @return true if it is the very ticker this deadline carries
     */
    public boolean isOn(LongSupplier other) {
        return ticker == other;
    }

    /**
     * Returns the ticker reading at which the deadline falls.
     *
     * @return the tick, in nanoseconds
     */
    public long tick() {
        return tick;
    }

    /**
     * Returns the time left, which is negative once the deadline has passed. It reads the ticker once.
     *
     * @return the time left
     */
    public Duration remaining() {
        return Duration.ofNanos(remainingNanos());
    }

    /**
     * Returns the nanoseconds left, negative once the deadline has passed. It reads the ticker once.
     *
     * @return the nanoseconds left
     */
    public long remainingNanos() {
        return tick - ticker.getAsLong();
    }

    /**
     * Says whether the deadline has been reached: no time is left, so a deadline exactly now has passed. It reads
     * the ticker once.
     *
     * @return true if {@link #remainingNanos()} is zero or negative
     */
    public boolean hasPassed() {
        return remainingNanos() <= 0;
    }

    /**
     * Returns this deadline or the one {@code limit} from now, whichever is earlier. On a tie it returns this. It
     * reads the ticker once.
     *
     * @param limit the longest time from now
     * @return the earlier deadline
     * @throws NullPointerException if the limit is null
     */
    public Deadline atMost(Duration limit) {
        long now = ticker.getAsLong();
        long own = tick - now;
        long other = Ticker.nanos(Objects.requireNonNull(limit, "limit"));
        return own <= other ? this : new Deadline(ticker, now + other);
    }

    /**
     * Returns the earlier of this deadline and another on the same ticker. On a tie it returns this.
     *
     * @param other the other deadline
     * @return the earlier one
     * @throws NullPointerException if the other deadline is null
     * @throws IllegalArgumentException if the other deadline is on a different ticker instance, where the readings
     *     cannot be compared
     */
    public Deadline earlier(Deadline other) {
        if (Objects.requireNonNull(other, "other").ticker != ticker) {
            throw new IllegalArgumentException("Deadlines on different tickers cannot be compared");
        }
        return other.tick - tick < 0 ? other : this;
    }

    /**
     * Returns this deadline moved by some nanoseconds, later if positive. The result stays within about 146 years of
     * now (it saturates there, even for a deadline made with {@link #at} far outside that), so a later
     * {@link #remaining()} cannot overflow. It reads the ticker once.
     *
     * @param nanos how far to move; negative for earlier
     * @return the moved deadline
     */
    public Deadline plusNanos(long nanos) {
        long now = ticker.getAsLong();
        long moved = clamp(tick - now) + clamp(nanos);
        return new Deadline(ticker, now + clamp(moved));
    }

    private static long clamp(long nanos) {
        return Math.max(-HALF, Math.min(HALF, nanos));
    }

    @Override
    public String toString() {
        return "Deadline[tick=" + tick + "]";
    }
}
