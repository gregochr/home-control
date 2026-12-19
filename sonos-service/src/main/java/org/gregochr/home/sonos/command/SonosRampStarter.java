package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampClock;
import org.gregochr.home.platform.core.command.RampStart;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosProblems;
import org.gregochr.home.sonos.room.VolumeValue;

/**
 * Resolves a ramp command into the ramp the queue installs (docs/STEP-9.md 2.3). It makes no device call: it reads the
 * topology the link already holds, and the volume the queue froze for the command.
 *
 * <p>It reads each other room's {@code appliedSequence} <strong>before</strong> it reads any level, so a write that
 * lands between the two is above the recorded sequence and is found; read after, it would be folded into the base and
 * written over. This service reads no member's level here (the ramp writes absolute levels, and a member that
 * differs is only found when it writes), so the order holds for the one level it does read, the room's own, which
 * the queue froze after the sequence was taken.
 */
final class SonosRampStarter {

    private final SonosTransport transport;
    private final RoomStates states;
    private final int maxActive;

    SonosRampStarter(SonosTransport transport, RoomStates states, int maxActive) {
        this.transport = transport;
        this.states = states;
        this.maxActive = maxActive;
    }

    Outcome.Executed start(Run run, RampSpec spec) {
        DeviceOutcomes.Usable usable = DeviceOutcomes.usable(
            transport.topology().flatMap(topology -> topology.groupOf(run.room().player())));
        if (!usable.ok()) {
            return usable.failure();
        }
        CommandLedger ledger = run.context().ledger();
        ResourceId own = run.room().resource();
        Set<ResourceId> others = others(usable.group(), own);
        Map<ResourceId, Long> sequences = new HashMap<>();
        others.forEach(member -> sequences.put(member, ledger.appliedSequence(member)));
        Optional<Outcome.Failed> refusal = refusal(run, ledger, own, others);
        if (refusal.isPresent()) {
            return refusal.get();
        }
        RampRequest request = spec.request();
        Integer from = request.from() != null ? request.from() : level(run.context().before());
        if (from == null) {
            return new Outcome.Failed(SonosProblems.conflict("The room's volume is not known yet", "volume-unknown"));
        }
        RampPlan plan = RampPlan.ofValues(request.curve(), SonosScales.VOLUME, from, request.to(), null, null,
            request.durationMs());
        RampClock.Start start = RampClock.start(run.context(), request.requestedStart());
        // The ramp writes its start level at once, so a report of the room's real pre-ramp level may still arrive
        // after that write lands: it is the watch's "before" level, so such a report is not mistaken for a change.
        Integer before = level(run.context().before());
        double beforeUnits = before != null ? before : plan.fromUnits();
        return new Outcome.Ongoing(new RampStart(request.rampKey(), request.fingerprint(), plan, start.startAt(),
            start.startTick(), beforeUnits, request.thenOff(), false, others, new ArrayList<>(others),
            sequences).limitedTo(new RampStart.Limit(maxActive, SonosProblems.rampLimit())));
    }

    /**
     * Why the ramp cannot start, or empty. The ramps on the other rooms of the group are not counted against the
     * limit: this ramp replaces them (they track rooms it tracks).
     */
    private Optional<Outcome.Failed> refusal(Run run, CommandLedger ledger, ResourceId own, Set<ResourceId> others) {
        if (states.fixedVolume(run.room().player())) {
            return Optional.of(DeviceOutcomes.fixedVolume());
        }
        long installed = states.catalogue().rooms().stream().map(Catalogue.RoomEntry::resource)
            .filter(resource -> !resource.equals(own) && !others.contains(resource))
            .filter(resource -> ledger.ramp(resource).isPresent()).count();
        return installed >= maxActive
            ? Optional.of(new Outcome.Failed(SonosProblems.rampLimit()))
            : Optional.empty();
    }

    /** The other rooms of the group that have a key, which is where their commands queue. */
    private Set<ResourceId> others(Group group, ResourceId own) {
        Set<ResourceId> found = new HashSet<>();
        List<GroupTarget> targets = GroupTarget.of(group, states.published(), states.maxVolume());
        for (GroupTarget target : targets) {
            target.resource().filter(resource -> !resource.equals(own)).ifPresent(found::add);
        }
        return found;
    }

    private static Integer level(Object before) {
        return before instanceof VolumeValue value ? value.volume() : null;
    }
}
