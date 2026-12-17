package org.gregochr.home.sonos.command;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Point;

/**
 * When a volume ramp's points are due (docs/STEP-9.md 2.2, 2.4). A speaker has no transition, so a point is due at
 * each of the schedule's own ticks; the next one is the first strictly after the last call's tick (a late call
 * resamples the curve, so the points it passed are not issued again), and the ramp's end is the platform's own. The
 * service wires {@link #nextCall} and {@link #choose} in as the platform's pacer; this class is not that interface
 * itself, because only the wiring package may name it.
 *
 * <p>It holds, for each ramp, the tick it last chose the ramp at: a point that has been taken but has not landed yet
 * must not be issued twice.
 */
public final class SonosRampPacing {

    private static final long FORGET_AFTER_NANOS = 5L * 60 * 1_000_000_000L;
    private static final long NANOS_PER_MILLI = 1_000_000L;

    private final Map<CommandId, Long> issued = new ConcurrentHashMap<>();
    private final Map<CommandId, Optional<Long>> beforeChoice = new ConcurrentHashMap<>();

    /**
     * Returns the tick the ramp's next point is due at.
     *
     * @param ramp the ramp as published
     * @param nowTick the ticker's reading
     * @return the tick, or empty to wait for the ramp's end
     */
    public Optional<Long> nextCall(RampView ramp, long nowTick) {
        long last = Long.MIN_VALUE;
        if (ramp.armed()) {
            last = ramp.landsAtTick();
        }
        Long chosen = issued.get(ramp.id());
        if (chosen != null) {
            last = Math.max(last, chosen);
        }
        for (Point point : ramp.schedule().points()) {
            long tick = ramp.startTick() + point.offsetMs() * NANOS_PER_MILLI;
            if (tick > last) {
                return Optional.of(tick);
            }
        }
        return Optional.empty();
    }

    /**
     * Chooses the ramps to call now: every ramp that is due, with the tick noted so it is not called twice.
     *
     * @param due the ramps that are due
     * @param nowTick the ticker's reading
     * @return the ramps to call
     */
    public List<RampView> choose(Collection<RampView> due, long nowTick) {
        for (RampView ramp : due) {
            beforeChoice.put(ramp.id(), Optional.ofNullable(issued.put(ramp.id(), nowTick)));
        }
        issued.entrySet().removeIf(entry -> nowTick - entry.getValue() > FORGET_AFTER_NANOS
            && due.stream().noneMatch(ramp -> ramp.id().equals(entry.getKey())));
        beforeChoice.keySet().removeIf(id -> !issued.containsKey(id));
        return List.copyOf(due);
    }

    /**
     * Gives back the choice of a ramp whose point was not queued (its queue's lock was busy): the tick it was last
     * chosen at goes back to what it was, so the runner's retry finds the point still due and does not lose it.
     *
     * @param ramp the ramp that was chosen and not served
     */
    public void declined(RampView ramp) {
        Optional<Long> before = beforeChoice.remove(ramp.id());
        if (before == null || before.isEmpty()) {
            issued.remove(ramp.id());
        } else {
            issued.put(ramp.id(), before.get());
        }
    }
}
