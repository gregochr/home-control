package org.gregochr.home.platform.core.testing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.FollowedClock;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * A {@link Clock} that only moves when a test says so. It is thread-safe.
 *
 * <p>Its {@link #ticker()} has three modes. By default the ticker follows the clock, so moving the clock moves it.
 * {@link #tickWith(LongSupplier)} gives it a source of its own that {@link #advance(Duration)} does not move.
 * {@link #coupleTicker(ManualTicker)} ties a {@link ManualTicker} to the clock so that {@code advance} moves both and
 * {@link #jumpTo(Instant)} moves only the wall clock, the way real time behaves. The instant, the tick and the mode
 * are one value, replaced together, so no reader sees one moved without the other and the modes exclude each other
 * without a gap.
 *
 * <p>The clock is a {@link FollowedClock}: {@link Ticker#forClock(Clock)} gives the one following ticker
 * ({@link #followingTicker()}), whose readings are always this clock's epoch nanoseconds whatever the mode. That is
 * the ticker the services' wall-clock shims use, so deadlines made on it can be compared and
 * {@link #momentOf(Deadline)} can recognise them.
 */
public final class ManualClock extends Clock implements FollowedClock {

    /** The instant a clock starts at unless a test says otherwise: 2026-12-05T10:00:00Z. */
    public static final Instant DEFAULT_START = Instant.parse("2026-12-05T10:00:00Z");

    private final AtomicReference<State> state;
    private final AtomicReference<Runnable> beforeAdvance = new AtomicReference<>();
    private final LongSupplier following;
    private final LongSupplier ticker;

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
        this.state = new AtomicReference<>(new State(start, 0, new Follows()));
        this.following = Ticker.following(this);
        this.ticker = this::reading;
    }

    /**
     * Moves the clock forward, and a coupled ticker with it.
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
        long nanos = Ticker.nanos(amount);
        state.updateAndGet(current -> new State(current.instant().plus(amount),
            current.mode() instanceof Coupled ? current.tick() + nanos : current.tick(), current.mode()));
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
     * wall-clock readings move: a ticker that a test keeps separately, or one coupled with
     * {@link #coupleTicker(ManualTicker)}, does not.
     *
     * @param instant where the clock reads from now on
     */
    public void jumpTo(Instant instant) {
        state.updateAndGet(current -> new State(instant, current.tick(), current.mode()));
    }

    /**
     * Returns the ticker of this clock: what a test hands to code that wants a ticker. In the default mode it
     * follows the clock: its readings move with {@link #advance} and {@link #jumpTo}.
     *
     * @return the ticker; always the same instance, so deadlines made on it can be compared
     */
    public LongSupplier ticker() {
        return ticker;
    }

    @Override
    public LongSupplier followingTicker() {
        return following;
    }

    private long reading() {
        State current = state.get();
        return switch (current.mode()) {
            case Separate separate -> separate.ticker().getAsLong();
            case Coupled _ -> current.tick();
            case Follows _ -> following.getAsLong();
        };
    }

    /**
     * Gives the {@link #ticker()}, including readers that took it earlier, a source of its own from now on, so a
     * test can step this wall clock either way while the ticker advances normally. {@link #advance(Duration)} does
     * not move that source.
     *
     * @param source the monotonic source to use instead of following the clock
     * @throws IllegalStateException if a ticker is already coupled with {@link #coupleTicker(ManualTicker)}
     */
    public void tickWith(LongSupplier source) {
        state.updateAndGet(current -> {
            if (current.mode() instanceof Coupled) {
                throw new IllegalStateException("The ticker is already coupled to this clock");
            }
            return new State(current.instant(), current.tick(), new Separate(source));
        });
    }

    /**
     * Couples a ticker to this clock, so a test can step the wall clock either way while the ticker moves only
     * forwards, as real time does: {@link #advance(Duration)} moves the wall clock and the ticker together, and
     * {@link #jumpTo(Instant)} moves only the wall clock. {@link #ticker()} then reads the coupled ticker. From now
     * on the clock drives the ticker, which can no longer be advanced on its own; the ticker's reading at this
     * moment is where it starts.
     *
     * @param manualTicker the ticker to couple
     * @throws IllegalStateException if a ticker is already coupled or {@link #tickWith(LongSupplier)} was used
     */
    public void coupleTicker(ManualTicker manualTicker) {
        long start = manualTicker.getAsLong();
        state.updateAndGet(current -> {
            if (!(current.mode() instanceof Follows)) {
                throw new IllegalStateException("This clock's ticker is already set");
            }
            return new State(current.instant(), start, new Coupled(manualTicker));
        });
        manualTicker.drivenBy(() -> state.get().tick());
    }

    /**
     * Says whether {@link #ticker()} follows this clock, so that its readings are the clock's epoch nanoseconds. It
     * does unless a ticker of its own was given with {@link #tickWith(LongSupplier)} or coupled.
     *
     * @return true if the ticker follows the clock
     */
    public boolean tickerFollowsClock() {
        return state.get().mode() instanceof Follows;
    }

    /**
     * Returns the reading of the coupled ticker, or empty when no ticker is coupled.
     *
     * @return the coupled ticker's reading in nanoseconds
     */
    public OptionalLong coupledTick() {
        State current = state.get();
        return current.mode() instanceof Coupled ? OptionalLong.of(current.tick()) : OptionalLong.empty();
    }

    /**
     * Returns the wall-clock moment a deadline stands for, when that can be said truthfully: the deadline is on the
     * following ticker (its tick is epoch nanoseconds, so the moment is read from it without looking at the clock),
     * or on this clock's {@link #ticker()}, its coupled ticker or its separate one (the moment is now plus the time
     * left). A deadline on any other ticker has no moment on this clock.
     *
     * @param deadline the deadline
     * @return the moment, or empty if the deadline is on a ticker that has nothing to do with this clock
     */
    public Optional<Instant> momentOf(Deadline deadline) {
        State current = state.get();
        boolean follows = current.mode() instanceof Follows;
        if (deadline.isOn(following) || follows && deadline.isOn(ticker)) {
            return Optional.of(Instant.EPOCH.plusNanos(deadline.tick()));
        }
        boolean own = deadline.isOn(ticker) || switch (current.mode()) {
            case Coupled coupled -> deadline.isOn(coupled.ticker());
            case Separate separate -> deadline.isOn(separate.ticker());
            case Follows _ -> false;
        };
        return own ? Optional.of(current.instant().plus(deadline.remaining())) : Optional.empty();
    }

    @Override
    public Instant instant() {
        return state.get().instant();
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    /** How the ticker is made. */
    private sealed interface Mode permits Follows, Separate, Coupled {
    }

    /** The ticker follows the wall clock. */
    private record Follows() implements Mode {
    }

    /** The ticker is a source of the test's own. */
    private record Separate(LongSupplier ticker) implements Mode {
    }

    /** The ticker is a manual ticker that the clock moves with its advance. */
    private record Coupled(ManualTicker ticker) implements Mode {
    }

    /** The wall-clock reading, the coupled tick and the mode, replaced together so a reader never sees a part. */
    private record State(Instant instant, long tick, Mode mode) {
    }
}
