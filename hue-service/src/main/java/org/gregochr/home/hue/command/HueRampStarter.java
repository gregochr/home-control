package org.gregochr.home.hue.command;

import java.util.List;
import java.util.Set;

import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.hue.catalogue.Lighting;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampClock;
import org.gregochr.home.platform.core.command.RampStart;
import org.gregochr.home.platform.core.ramp.RampPlan;

/**
 * Starts a ramp (STEP-9 2.9): it resolves the request against the group's state and checks what needs state, and it
 * makes no device call. It hands back {@code Outcome.Ongoing}, which the queue installs in the same critical section
 * that frees the worker, so there is never a moment when a ramp has touched a light and is not in its slot.
 *
 * <p>It resolves {@code from} (the brightness the group is at, or 0 when it is off) and {@code mirekFrom} (the group's
 * reported colour temperature) from the state just before the command, and fails the command {@code conflict} with a
 * {@code reason} when the service already runs as many ramps as it allows ({@code ramp-limit}; the check here is an
 * early answer, and the install makes it final, under one lock across every group, so two ramps on different groups
 * cannot both take the last slot), when it has no colour temperature to start from ({@code no-mirek}), or no
 * brightness ({@code no-brightness}).
 */
final class HueRampStarter {

    private final int maxActive;

    HueRampStarter(int maxActive) {
        this.maxActive = maxActive;
    }

    Outcome.Executed start(RampSpec spec, ExecutionContext context, Catalogue current) {
        RampRequest request = spec.request();
        ResourceId group = context.resource();
        Lighting before = Lighting.from(context.before());
        boolean on = Boolean.TRUE.equals(before.on());
        Integer mirekFrom = mirekFrom(request, before);
        Outcome.Failed refusal = refusal(request, before, on, mirekFrom,
            ActiveRamps.count(context.ledger(), current, group) >= maxActive);
        if (refusal != null) {
            return refusal;
        }
        double from = request.from() != null ? request.from() : on ? before.brightness() : 0.0;
        RampPlan plan = RampPlan.ofValues(request.curve(), HueScales.BRIGHTNESS, from, request.to(), mirekFrom,
            request.mirekTo(), request.durationMs());
        RampClock.Start start = RampClock.start(context, request.requestedStart());
        double beforeUnits = on && before.brightness() != null ? HueScales.BRIGHTNESS.toUnits(before.brightness())
            : 0.0;
        return new Outcome.Ongoing(new RampStart(request.rampKey(), request.fingerprint(), plan, start.startAt(),
            start.startTick(), beforeUnits, request.thenOff(), !on, Set.of(), overlaps(current, group))
            .limitedTo(new RampStart.Limit(maxActive, HueProblems.rampLimit())));
    }

    private static Integer mirekFrom(RampRequest request, Lighting before) {
        if (request.mirekFrom() != null) {
            return request.mirekFrom();
        }
        return request.mirekTo() != null ? before.mirek() : null;
    }

    /** Why the ramp cannot start, or null. */
    private static Outcome.Failed refusal(RampRequest request, Lighting before, boolean on, Integer mirekFrom,
            boolean full) {
        if (full) {
            return new Outcome.Failed(HueProblems.rampLimit());
        }
        if (request.from() == null && on && before.brightness() == null) {
            return new Outcome.Failed(HueProblems.noBrightness());
        }
        if (request.mirekTo() != null && mirekFrom == null) {
            return new Outcome.Failed(HueProblems.noMirek());
        }
        return null;
    }

    /** The groups that share lights with this one: a ramp on any of them is replaced by the newer of the two. */
    private static List<ResourceId> overlaps(Catalogue current, ResourceId group) {
        return current.overlap().of(group).stream().filter(other -> !HueKinds.HOME.equals(other)).toList();
    }
}
