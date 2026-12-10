package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.GroupingValue;
import org.gregochr.home.sonos.room.RoomStates;

/**
 * Group, ungroup and group/toggle: one join or leave under the topology write lock. The command reads the topology
 * fresh, decides from that read, makes at most one call, reads again until the speakers agree (up to a cap), and
 * publishes what it read before it succeeds. A join goes to the coordinator of the target's group, so the room
 * reports the coordinator it really joined. A room already where it should be is a noop. Nothing is rolled back.
 */
final class GroupRunner {

    private static final String TARGET = "to";

    private final SonosTransport transport;
    private final RoomStates states;
    private final HouseholdLocks locks;
    private final TopologyWork work;

    GroupRunner(SonosTransport transport, RoomStates states, HouseholdLocks locks, TopologyWork work) {
        this.transport = transport;
        this.states = states;
        this.locks = locks;
        this.work = work;
    }

    Outcome.Executed run(Run run, GroupingSpec spec) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return locks.underTopologyWrite(run.lockDeadline(), () -> {
            TopologyWork.Read before = work.fresh(run);
            if (before.failure() != null) {
                return before.failure();
            }
            if (before.topology().groupOf(run.room().player()).isEmpty()) {
                return DeviceOutcomes.gone();
            }
            return switch (spec) {
                case GroupSpec group -> join(run, before.topology(), group.to());
                case UngroupSpec ungroup -> leave(run, before.topology());
                case GroupToggleSpec toggle -> toggle(run, before.topology(), toggle.defaultCoordinator());
            };
        });
    }

    private Outcome.Executed toggle(Run run, Topology before, String defaultKey) throws InterruptedException {
        Optional<Catalogue.RoomEntry> target = target(defaultKey, before);
        if (target.isEmpty()) {
            return targetGone();
        }
        boolean together = before.groupOf(target.get().player()).map(Group::members)
            .filter(members -> members.contains(run.room().player())).isPresent();
        return together ? leave(run, before) : joinGroupOf(run, before, target.get());
    }

    private Outcome.Executed join(Run run, Topology before, String to) throws InterruptedException {
        Optional<Catalogue.RoomEntry> target = target(to, before);
        return target.isEmpty() ? targetGone() : joinGroupOf(run, before, target.get());
    }

    private Outcome.Executed joinGroupOf(Run run, Topology before, Catalogue.RoomEntry target)
        throws InterruptedException {
        PlayerId self = run.room().player();
        Group group = before.groupOf(target.player()).orElseThrow();
        if (group.members().contains(self)) {
            return finish(run, before, before, true);
        }
        if (group.coordinator() == null) {
            return DeviceOutcomes.noCoordinator();
        }
        CallResult<Void> joined = transport.join(self, group.coordinator(), run.callDeadline());
        if (joined instanceof CallResult.Failure<Void> failure) {
            return DeviceOutcomes.failed(failure);
        }
        Predicate<Topology> done = topology -> topology.groupOf(self).map(Group::coordinator)
            .filter(group.coordinator()::equals).isPresent();
        return verified(run, before, done);
    }

    private Outcome.Executed leave(Run run, Topology before) throws InterruptedException {
        PlayerId self = run.room().player();
        if (before.groupOf(self).orElseThrow().members().size() == 1) {
            return finish(run, before, before, true);
        }
        CallResult<Void> left = transport.leave(self, run.callDeadline());
        if (left instanceof CallResult.Failure<Void> failure) {
            return DeviceOutcomes.failed(failure);
        }
        Predicate<Topology> done = topology -> topology.groupOf(self).map(Group::members)
            .filter(members -> members.size() == 1).isPresent();
        return verified(run, before, done);
    }

    private Outcome.Executed verified(Run run, Topology before, Predicate<Topology> done)
        throws InterruptedException {
        TopologyWork.Read after = work.verify(run, done);
        if (after.failure() != null) {
            return after.failure();
        }
        Outcome.Executed outcome = finish(run, before, after.topology(), false);
        return after.settled() ? outcome : DeviceOutcomes.regroupMismatch();
    }

    private Outcome.Executed finish(Run run, Topology before, Topology after, boolean noop) {
        work.publish(run, before, after, Set.of());
        // The outcome reports the grouping this command observed and verified in {@code after}, keyed by the
        // catalogue as it is now. It is deliberately not taken from the assembler's own topology: when the assembler
        // is already ahead of this read it ignores the read, and reporting its newer grouping would contradict the
        // noop or success this command is returning. Keys are stable per player, so no key is ever wrong; a member
        // that has left the catalogue since is simply not listed.
        GroupingValue applied = GroupingValue.of(states.catalogue(), after, run.room().player());
        return new Outcome.Succeeded(noop, applied);
    }

    /** The room the command joins the group of: in the catalogue and in the topology. */
    private Optional<Catalogue.RoomEntry> target(String key, Topology topology) {
        return states.catalogue().room(ResourceKey.of(key))
            .filter(room -> topology.groupOf(room.player()).isPresent());
    }

    private static Outcome.Executed targetGone() {
        return DeviceOutcomes.unknown(TARGET, "The room to join is no longer in the household");
    }
}
