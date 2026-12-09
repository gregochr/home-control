package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.time.Instant;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * The one ticker every deadline of a {@link SonosRig} is measured on, with the clock it belongs to: it follows the
 * clock, or is a manual ticker coupled to it so that {@code clock.jumpTo} steps only the wall clock, as an NTP step
 * does while {@code clock.advance} moves both.
 */
public final class RigTime {

    private final ManualClock clock;
    private final LongSupplier ticker;

    private RigTime(ManualClock clock, LongSupplier ticker) {
        this.clock = clock;
        this.ticker = ticker;
    }

    /** The ticker that follows the clock. */
    static RigTime following(ManualClock clock) {
        return new RigTime(clock, Ticker.forClock(clock));
    }

    /**
     * A rig whose clock has {@code stepping} coupled to it, every deadline of the rig on that coupled ticker. The
     * numbered players are each alone.
     */
    public static SonosRig stepping(ManualTicker stepping, int... players) {
        ManualClock clock = new ManualClock();
        clock.coupleTicker(stepping);
        return SonosRig.withTime(clock, new RigTime(clock, clock.ticker()), players);
    }

    /** The ticker, one instance for the whole rig. */
    public LongSupplier ticker() {
        return ticker;
    }

    /** The deadline that is {@code length} from now on the rig's ticker. */
    public Deadline after(Duration length) {
        return Deadline.after(ticker, length);
    }

    /** The wall-clock moment a deadline of the rig stands for: now plus what is left. */
    public Instant momentOf(Deadline deadline) {
        return clock.momentOf(deadline).orElseThrow();
    }
}
