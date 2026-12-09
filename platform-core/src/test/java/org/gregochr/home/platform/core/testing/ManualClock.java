package org.gregochr.home.platform.core.testing;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.time.Ticker;

/**
 * A {@link Clock} that only moves when a test says so. It is thread-safe.
 *
 * <p>Its {@link #ticker()} has three modes. By default the ticker follows the clock, so moving the clock moves it.
 * {@link #tickWith(LongSupplier)} gives it a source of its own that {@link #advance(Duration)} does not move.
 * {@link #coupleTicker(ManualTicker)} ties a {@link ManualTicker} to the clock so that {@code advance} moves both and
 * {@link #jumpTo(Instant)} moves only the wall clock, the way real time behaves; the instant and the tick are held
 * together, so no reader sees one moved and not the other.
 */
public final class ManualClock extends Clock {

    /** The instant a clock starts at unless a test says otherwise: 2026-12-05T10:00:00Z. */
    public static final Instant DEFAULT_START = Instant.parse("2026-12-05T10:00:00Z");

    private final AtomicReference<State> state;
    private final AtomicReference<Runnable> beforeAdvance = new AtomicReference<>();
    private final AtomicReference<LongSupplier> separate = new AtomicReference<>();
    private final AtomicReference<ManualTicker> coupled = new AtomicReference<>();
    private final LongSupplier following = Ticker.forClock(this);
    private final LongSupplier ticker = this::reading;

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
        this.state = new AtomicReference<>(new State(start, 0));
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
        state.updateAndGet(current -> new State(current.instant().plus(amount),
            coupled.get() != null ? current.tick() + amount.toNanos() : current.tick()));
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
        state.updateAndGet(current -> new State(instant, current.tick()));
    }

    /**
     * Returns the ticker of this clock (what the platform uses by default for a clock that is not the system clock).
     * In the default mode it follows the clock: its readings move with {@link #advance} and {@link #jumpTo}.
     *
     * @return the ticker; always the same instance, so deadlines made on it can be compared
     */
    public LongSupplier ticker() {
        return ticker;
    }

    private long reading() {
        LongSupplier own = separate.get();
        if (own != null) {
            return own.getAsLong();
        }
        return coupled.get() != null ? state.get().tick() : following.getAsLong();
    }

    /**
     * Gives the {@link #ticker()}, including readers that took it earlier, a source of its own from now on, so a
     * test can step this wall clock either way while the ticker advances normally. {@link #advance(Duration)} does
     * not move that source.
     *
     * @param ticker the monotonic source to use instead of following the clock
     * @throws IllegalStateException if a ticker is already coupled with {@link #coupleTicker(ManualTicker)}
     */
    public void tickWith(LongSupplier ticker) {
        if (coupled.get() != null) {
            throw new IllegalStateException("The ticker is already coupled to this clock");
        }
        separate.set(ticker);
    }

    /**
     * Couples a ticker to this clock, so a test can step the wall clock either way while the ticker moves only
     * forwards, as real time does: {@link #advance(Duration)} moves the wall clock and the ticker together, and
     * {@link #jumpTo(Instant)} moves only the wall clock. {@link #ticker()} then reads the coupled ticker. From now
     * on the clock drives the ticker, which can no longer be advanced on its own. Call it once, before the clock is
     * used by other threads; the ticker's reading at that moment is where it starts.
     *
     * @param manualTicker the ticker to couple
     * @throws IllegalStateException if a ticker is already coupled or {@link #tickWith(LongSupplier)} was used
     */
    public void coupleTicker(ManualTicker manualTicker) {
        if (separate.get() != null || !coupled.compareAndSet(null, manualTicker)) {
            throw new IllegalStateException("This clock's ticker is already set");
        }
        state.updateAndGet(current -> new State(current.instant(), manualTicker.getAsLong()));
        manualTicker.drivenBy(() -> state.get().tick());
    }

    /**
     * Says whether {@link #ticker()} follows this clock, so that its readings are the clock's epoch nanoseconds. It
     * does unless a ticker of its own was given with {@link #tickWith(LongSupplier)} or coupled.
     *
     * @return true if the ticker follows the clock
     */
    public boolean tickerFollowsClock() {
        return separate.get() == null && coupled.get() == null;
    }

    /**
     * Returns the reading of the coupled ticker, or empty when no ticker is coupled.
     *
     * @return the coupled ticker's reading in nanoseconds
     */
    public OptionalLong coupledTick() {
        return coupled.get() == null ? OptionalLong.empty() : OptionalLong.of(state.get().tick());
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

    /** The wall-clock reading and the coupled tick, replaced together so a reader never sees one without the other. */
    private record State(Instant instant, long tick) {
    }
}
