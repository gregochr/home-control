package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ramp.RampPlan;

/** A ramp command for tests: it starts a ramp over its plan when it runs, and never cancels another by itself. */
record RampSpec(String rampKey, String fingerprint, RampPlan plan, boolean thenOff, Set<ResourceId> members,
        List<ResourceId> overlaps) implements RampCommand {

    @Override
    public String name() {
        return "ramp";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(new CommandFamily(RampRig.LIGHTING));
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(new CommandFamily(RampRig.LIGHTING));
    }

    @Override
    public boolean readsAtRunTime() {
        return false;
    }

    @Override
    public Optional<Duration> staleAfter() {
        return Optional.empty();
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return Optional.empty();
    }

    @Override
    public Object desired(Object before) {
        return before;
    }

    @Override
    public RampEffect onRamp(CommandFamily ramping) {
        return RampEffect.NONE;
    }

    /** The ramp this command starts when it runs, at the instant and tick the context gives. */
    RampStart startedBy(ExecutionContext context, boolean onPending) {
        java.time.Instant now = context.clock().instant();
        java.util.Map<ResourceId, Long> seen = new java.util.HashMap<>();
        members.forEach(member -> seen.put(member, context.ledger().appliedSequence(member)));
        return new RampStart(rampKey, fingerprint, plan, now, RampClock.startTick(context, now), plan.fromUnits(),
            thenOff, onPending, members, overlaps, seen);
    }
}
