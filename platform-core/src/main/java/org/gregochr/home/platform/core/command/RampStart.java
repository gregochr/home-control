package org.gregochr.home.platform.core.command;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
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
 * @param beforeUnits the level before the ramp, which a watch judges the first reports by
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
 */
public record RampStart(String rampKey, String fingerprint, RampPlan plan, Instant startAt, long startTick,
        double beforeUnits, boolean thenOff, boolean onPending, Set<ResourceId> members,
        List<ResourceId> overlaps, Map<ResourceId, Long> memberSequences) {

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
            Map.of());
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
        members = Set.copyOf(members);
        overlaps = List.copyOf(overlaps);
        memberSequences = Map.copyOf(memberSequences);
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
