package org.gregochr.home.hue.command;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeLimiter;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.time.Ticker;

/**
 * The bridge-wide budget of Hue ramps (STEP-9 2.6). It owns the ramps' share of the limiter:
 * <ul>
 *   <li>at most one ramp call is in flight bridge-wide, counted from the moment a point has its turn at the limiter
 *       ({@link #tryHold}) until its call ends ({@link #release}), not from enqueue, so a ramp whose queue is blocked
 *       behind a slow user command holds no budget;
 *   <li>a point is issued only while the limiter {@linkplain BridgeLimiter#quiet() is quiet}, so a user command
 *       waits at most one slot behind a ramp call;
 *   <li>the ramp chosen is reserved from the moment it is chosen, for at most a slot, so that no second ramp is
 *       chosen in the gap between the choice and the point's turn at the limiter, when the limiter is quiet and the
 *       budget is not yet held;
 *   <li>the ramps are served round-robin: of those due, the one that has waited longest goes first, and a ramp whose
 *       end is due goes before one that is not.
 * </ul>
 * So ramp calls run at most one a second in total. Both methods the runner calls are lock-free and never block: they
 * run on the scheduler's shared thread.
 */
public final class HueRampPacer implements RampPacer {

    /** The spacing the limiter keeps after a group call, which a ramp keeps between its own calls too. */
    private static final long SLOT_NANOS = Ticker.nanos(BridgeLimiter.GROUP_SPACING);

    /** More ramps than this cannot be active (the ramp limit is lower), so older entries are only leftovers. */
    private static final int REMEMBERED = 64;

    private final BridgeLimiter limiter;
    private final AtomicReference<CommandId> holder = new AtomicReference<>();
    private final AtomicReference<Reservation> reserved = new AtomicReference<>();
    private final Map<CommandId, Long> sentAt = new LinkedHashMap<>(16, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        @Override
        protected boolean removeEldestEntry(Map.Entry<CommandId, Long> eldest) {
            return size() > REMEMBERED;
        }
    };

    /**
     * Creates the pacer.
     *
     * @param limiter the bridge's one limiter, which says whether its line is empty
     */
    public HueRampPacer(BridgeLimiter limiter) {
        this.limiter = limiter;
    }

    @Override
    public Optional<Long> nextCall(RampView ramp, long nowTick) {
        long landed = ramp.armed() ? ramp.landsAtTick() : ramp.startTick();
        long due = later(landed, ramp.startTick());
        OptionalLong last = lastSent(ramp.id());
        if (last.isPresent()) {
            due = later(due, last.getAsLong() + SLOT_NANOS);
        }
        return Optional.of(earlier(due, ramp.endTick()));
    }

    @Override
    public List<RampView> choose(Collection<RampView> due, long nowTick) {
        if (holder.get() != null || !limiter.quiet()) {
            return List.of();
        }
        Optional<RampView> first = due.stream()
            .min(Comparator.<RampView, Boolean>comparing(ramp -> nowTick - ramp.endTick() < 0)
                .thenComparing(ramp -> lastSent(ramp.id()).orElse(Long.MIN_VALUE), Long::compare)
                .thenComparingLong(RampView::sequence));
        Reservation current = reserved.get();
        boolean another = current != null && nowTick - current.tick() < SLOT_NANOS
            && first.isPresent() && !current.ramp().equals(first.get().id());
        if (first.isEmpty() || another
                || !reserved.compareAndSet(current, new Reservation(first.get().id(), nowTick))) {
            return List.of();
        }
        return List.of(first.get());
    }

    /**
     * Takes the ramp budget for a call that has just had its turn at the limiter.
     *
     * @param ramp the ramp making the call
     * @return true if the budget is the ramp's now (or already was, for a retried call); false if another ramp's call
     *     holds it, and this point is skipped
     */
    boolean tryHold(CommandId ramp) {
        CommandId current = holder.get();
        return ramp.equals(current) || holder.compareAndSet(null, ramp);
    }

    /**
     * Gives the budget back when a ramp's call ends, whatever it came to. Nothing happens if the ramp does not hold it.
     *
     * @param ramp the ramp
     */
    void release(CommandId ramp) {
        holder.compareAndSet(ramp, null);
        Reservation current = reserved.get();
        if (current != null && current.ramp().equals(ramp)) {
            reserved.compareAndSet(current, null);
        }
    }

    /**
     * Notes that a ramp sent a call at a tick, so its next one keeps a slot's spacing and its interval is measured.
     *
     * @param ramp the ramp
     * @param tick the ticker's reading
     */
    void sent(CommandId ramp, long tick) {
        synchronized (sentAt) {
            sentAt.put(ramp, tick);
        }
    }

    /**
     * Returns when a ramp last sent a call.
     *
     * @param ramp the ramp
     * @return the tick, or empty if it has sent none
     */
    OptionalLong lastSent(CommandId ramp) {
        synchronized (sentAt) {
            Long tick = sentAt.get(ramp);
            return tick == null ? OptionalLong.empty() : OptionalLong.of(tick);
        }
    }

    /** The ramp chosen to make the next call, and when. */
    private record Reservation(CommandId ramp, long tick) {
    }

    /** Both ticks are on the ticker, so they are compared as differences. */
    private static long later(long first, long second) {
        return first - second >= 0 ? first : second;
    }

    private static long earlier(long first, long second) {
        return first - second <= 0 ? first : second;
    }
}
