package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.ramp.RampPlan;

/**
 * A resolved and validated ramp, which a ramp command's executor hands back as {@link Outcome.Ongoing} and the
 * worker's {@code finish()} installs (STEP-9 2.3). The executor makes no device call.
 *
 * @param rampKey the client's idempotency key
 * @param fingerprint the normalised body, which a re-post of the key is compared by
 * @param plan the curve, from the resolved start to the end, in units
 * @param startAt when the ramp starts, on the wall clock, for the {@code ramp} member of the state
 * @param startTick when it starts, on the ticker, from {@link RampClock#startTick}
 * @param beforeUnits the lowest level the rooms had before the ramp, which a watch judges the first reports by (with
 *     {@code beforeHigh}, the before span; the one level of a ramp that has a single resource)
 * @param thenOff true if the device is switched off or paused at the end
 * @param onPending true if the ramp's calls must carry "turn on" until one lands
 * @param members the other resources the ramp writes, whose own writes it tells from an override by a sequence each
 *     (the other rooms of a Sonos group); the ramp's own resource is always tracked
 * @param overlaps the resources whose ramps overlap this one, which the older of two never outlives (Hue)
 * @param memberSequences each member's newest applied command sequence: the ramp has seen every write up to it, and
 *     a later one is an override unless it rebases. The starter must read these <strong>before</strong> it reads
 *     the members' levels: a write that lands between the two reads is then above the sequence, and is found; read
 *     after, it would be folded into the base and silently written over. A member with no entry is taken to have
 *     been seen up to the ramp command's own sequence
 * @param limit how many ramps the service may hold at once, which the install enforces under the queue lock and a
 *     link-wide lock so that no two installs on different resources both pass; null for no limit
 * @param beforeHigh the highest level the rooms had before the ramp: a ramp over a group is judged against the
 *     span from {@code beforeUnits} to this, as every tracked room may still report its own old level; equal to
 *     {@code beforeUnits} for one level (the compact constructor puts the lower in {@code beforeUnits})
 */
public record RampStart(String rampKey, String fingerprint, RampPlan plan, Instant startAt, long startTick,
        double beforeUnits, boolean thenOff, boolean onPending, Set<ResourceId> members,
        List<ResourceId> overlaps, Map<ResourceId, Long> memberSequences, Limit limit, double beforeHigh) {

    /**
     * How many ramps the service may hold at once, and how an install that would exceed it fails.
     *
     * @param max the most ramps installed at once, across every resource; at least 1
     * @param problem the failure of the ramp that would be one too many
     */
    public record Limit(int max, Problem problem) {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if the problem is null
         * @throws IllegalArgumentException if max is below 1
         */
        public Limit {
            Objects.requireNonNull(problem, "problem");
            if (max < 1) {
                throw new IllegalArgumentException("max must be at least 1");
            }
        }
    }

    /**
     * Creates a ramp start whose rooms all had one level before it.
     *
     * @param rampKey the key
     * @param fingerprint the fingerprint
     * @param plan the plan
     * @param startAt the start instant
     * @param startTick the start tick
     * @param beforeUnits the level before the ramp
     * @param thenOff whether the device is switched off or paused at the end
     * @param onPending whether the device is turned on by the first call
     * @param members the members
     * @param overlaps the overlapping resources
     * @param memberSequences each member's newest applied sequence
     * @param limit the limit on ramps, or null
     */
    public RampStart(String rampKey, String fingerprint, RampPlan plan, Instant startAt, long startTick,
            double beforeUnits, boolean thenOff, boolean onPending, Set<ResourceId> members,
            List<ResourceId> overlaps, Map<ResourceId, Long> memberSequences, Limit limit) {
        this(rampKey, fingerprint, plan, startAt, startTick, beforeUnits, thenOff, onPending, members, overlaps,
            memberSequences, limit, beforeUnits);
    }

    /**
     * Creates a ramp start with no limit on how many ramps run at once.
     *
     * @param rampKey the key
     * @param fingerprint the fingerprint
     * @param plan the plan
     * @param startAt the start instant
     * @param startTick the start tick
     * @param beforeUnits the level before the ramp
     * @param thenOff whether the device is switched off or paused at the end
     * @param onPending whether the device is turned on by the first call
     * @param members the members
     * @param overlaps the overlapping resources
     * @param memberSequences each member's newest applied sequence
     */
    public RampStart(String rampKey, String fingerprint, RampPlan plan, Instant startAt, long startTick,
            double beforeUnits, boolean thenOff, boolean onPending, Set<ResourceId> members,
            List<ResourceId> overlaps, Map<ResourceId, Long> memberSequences) {
        this(rampKey, fingerprint, plan, startAt, startTick, beforeUnits, thenOff, onPending, members, overlaps,
            memberSequences, null);
    }

    /**
     * Creates a ramp start that recorded no member's applied sequence.
     *
     * @param rampKey the key
     * @param fingerprint the fingerprint
     * @param plan the plan
     * @param startAt the start instant
     * @param startTick the start tick
     * @param beforeUnits the level before the ramp
     * @param thenOff whether the device is switched off or paused at the end
     * @param onPending whether the device is turned on by the first call
     * @param members the members
     * @param overlaps the overlapping resources
     */
    public RampStart(String rampKey, String fingerprint, RampPlan plan, Instant startAt, long startTick,
            double beforeUnits, boolean thenOff, boolean onPending, Set<ResourceId> members,
            List<ResourceId> overlaps) {
        this(rampKey, fingerprint, plan, startAt, startTick, beforeUnits, thenOff, onPending, members, overlaps,
            Map.of(), null);
    }

    /**
     * Checks the parts and copies the collections.
     *
     * @throws NullPointerException if a part is null
     */
    public RampStart {
        Objects.requireNonNull(rampKey, "rampKey");
        Objects.requireNonNull(fingerprint, "fingerprint");
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(startAt, "startAt");
        double low = Math.min(beforeUnits, beforeHigh);
        beforeHigh = Math.max(beforeUnits, beforeHigh);
        beforeUnits = low;
        members = Set.copyOf(members);
        overlaps = List.copyOf(overlaps);
        memberSequences = Map.copyOf(memberSequences);
    }

    /**
     * Returns this start with a limit on how many ramps the service may hold when it installs.
     *
     * @param cap the limit
     * @return the start, limited
     */
    public RampStart limitedTo(Limit cap) {
        return new RampStart(rampKey, fingerprint, plan, startAt, startTick, beforeUnits, thenOff, onPending, members,
            overlaps, memberSequences, cap, beforeHigh);
    }

    /**
     * Tells whether the ramp changes nothing: it starts where it ends, in level and in colour temperature. It still
     * waits until its end, applies {@code thenOff}, and succeeds with {@code noop} (STEP-9 2.1).
     *
     * @return true if there is nothing to change
     */
    public boolean noop() {
        return Double.compare(plan.fromUnits(), plan.toUnits()) == 0
            && Objects.equals(plan.mirekFrom(), plan.mirekTo());
    }
}
