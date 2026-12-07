package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The write phase of a play that names members or a volume (docs/PLAN.md section 5.4a, steps 2 to 7), run under the
 * topology write lock: a fresh read; each target room's own volume while it is still where it is, so a speaker that
 * joins a group that is already playing never plays at its old volume; the regroup, with this room as the
 * coordinator (it leaves its group if it is not one, unlisted members leave, listed rooms join, all in key order);
 * the verifying read; and the publication of what was read. A sequence stops at its first failure and nothing is
 * rolled back: the problem's {@code failedStep} says how far it got. No volume lock is taken, because the write lock
 * already excludes every volume writer.
 */
final class PlayWrites {

    private static final Logger LOG = LoggerFactory.getLogger(PlayWrites.class);
    private static final String GROUP_STEP = "group/";

    /**
     * The end of the write phase: the coordinator to play on, or the failure to report, and whether what was read was
     * already published (which also cleared the settling of the rooms whose volume was written).
     */
    record Written(PlayerId coordinator, Outcome.Executed failure, boolean published) {

        static Written failed(Outcome.Executed failure) {
            return new Written(null, failure, false);
        }

        static Written played(PlayerId coordinator) {
            return new Written(coordinator, null, true);
        }
    }

    private final SonosTransport transport;
    private final RoomStates states;
    private final Supplier<CommandQueues> queues;
    private final TopologyWork work;

    PlayWrites(SonosTransport transport, RoomStates states, Supplier<CommandQueues> queues, TopologyWork work) {
        this.transport = transport;
        this.states = states;
        this.queues = queues;
        this.work = work;
    }

    Written write(Run run, PlaySpec spec) throws InterruptedException {
        List<PlayerId> volumeSet = new ArrayList<>();
        Written written = steps(run, spec, volumeSet);
        if (written.failure() != null && !written.published()) {
            release(volumeSet);
        }
        return written;
    }

    /**
     * After a failure that published nothing: the rooms whose volume had been written still get their settling cleared
     * and their volume read again, so state shows what the speakers now have.
     */
    private void release(List<PlayerId> volumeSet) {
        Catalogue catalogue = states.catalogue();
        for (PlayerId player : volumeSet) {
            catalogue.roomOf(player).ifPresent(room -> queues.get().clearSettling(room.resource()));
            transport.refresh(player, EventService.RENDERING_CONTROL);
        }
    }

    private Written steps(Run run, PlaySpec spec, List<PlayerId> volumeSet) throws InterruptedException {
        PlayerId self = run.room().player();
        TopologyWork.Read first = work.fresh(run);
        if (first.failure() != null) {
            return Written.failed(first.failure());
        }
        Topology before = first.topology();
        Optional<Group> own = before.groupOf(self).filter(group -> group.coordinator() != null);
        if (own.isEmpty()) {
            return Written.failed(DeviceOutcomes.gone());
        }
        Optional<List<Catalogue.RoomEntry>> target = target(run, spec, before, own.get());
        if (target.isEmpty()) {
            return Written.failed(DeviceOutcomes.unknown("member", "A member is no longer in the household"));
        }
        Optional<Outcome.Executed> failure = spec.volume() == null ? Optional.empty()
            : volumes(run, spec.volume(), target.get(), volumeSet);
        if (failure.isPresent()) {
            return Written.failed(failure.get());
        }
        if (spec.members() != null) {
            return regrouped(run, before, own.get(), target.get(), volumeSet);
        }
        work.publish(run, before, before, volumeSet);
        return Written.played(own.get().coordinator());
    }

    private Written regrouped(Run run, Topology before, Group own, List<Catalogue.RoomEntry> target,
                              List<PlayerId> volumeSet) throws InterruptedException {
        PlayerId self = run.room().player();
        Set<PlayerId> wanted = new HashSet<>();
        target.forEach(room -> wanted.add(room.player()));
        Optional<Outcome.Executed> failure = regroup(run, own, target, wanted);
        if (failure.isPresent()) {
            return Written.failed(failure.get());
        }
        TopologyWork.Read after = work.verify(run, topology -> topology.groupOf(self)
            .filter(group -> self.equals(group.coordinator()) && Set.copyOf(group.members()).equals(wanted))
            .isPresent());
        if (after.failure() != null) {
            return Written.failed(after.failure());
        }
        work.publish(run, before, after.topology(), volumeSet);
        return after.settled() ? Written.played(self)
            : new Written(null, DeviceOutcomes.regroupMismatch(), true);
    }

    /** The rooms of the group the command makes, by key: this room and the members, or this room's group. */
    private Optional<List<Catalogue.RoomEntry>> target(Run run, PlaySpec spec, Topology before, Group own) {
        Catalogue catalogue = states.catalogue();
        TreeMap<String, Catalogue.RoomEntry> rooms = new TreeMap<>();
        if (spec.members() == null) {
            own.members().stream().flatMap(player -> catalogue.roomOf(player).stream())
                .forEach(room -> rooms.put(room.key().value(), room));
            return Optional.of(List.copyOf(rooms.values()));
        }
        rooms.put(run.room().key().value(), run.room());
        for (String key : spec.members()) {
            Optional<Catalogue.RoomEntry> member = catalogue.room(ResourceKey.of(key))
                .filter(room -> before.player(room.player()).isPresent());
            if (member.isEmpty()) {
                return Optional.empty();
            }
            rooms.put(key, member.get());
        }
        return Optional.of(List.copyOf(rooms.values()));
    }

    /**
     * Sets every target room to the volume, each capped at its own maximum; a fixed-volume room is skipped. A room's
     * queued set-volume commands are superseded just before its own write, so a room the sequence never reaches keeps
     * them. The sequence stops at the first failure; the rooms written so far are in {@code volumeSet}.
     */
    private Optional<Outcome.Executed> volumes(Run run, int volume, List<Catalogue.RoomEntry> target,
                                               List<PlayerId> volumeSet) {
        CommandQueues commandQueues = queues.get();
        for (Catalogue.RoomEntry room : target) {
            if (states.fixedVolume(room.player())) {
                LOG.info("Play volume skipped a fixed-volume room room={}", room.key());
                continue;
            }
            commandQueues.supersedeQueued(room.resource(), SonosKinds.VOLUME, run.command().id());
            CallResult<Void> result = transport.setVolume(room.player(), Math.min(volume, room.volumeCap()),
                run.callDeadline());
            if (result instanceof CallResult.Failure<Void> failure) {
                return Optional.of(DeviceOutcomes.failed(failure, "volume/" + room.key()));
            }
            volumeSet.add(room.player());
        }
        return Optional.empty();
    }

    /**
     * Makes this room the coordinator of exactly the wanted rooms: it leaves its group if it is not a coordinator,
     * then each unlisted member of its group leaves, then each listed room not yet in its group joins it. A listed
     * room that was another group's coordinator leaves that group by joining this one (docs/PLAN.md section 5.4).
     */
    private Optional<Outcome.Executed> regroup(Run run, Group own, List<Catalogue.RoomEntry> target,
                                               Set<PlayerId> wanted) {
        PlayerId self = run.room().player();
        Set<PlayerId> inGroup = new HashSet<>(own.members());
        if (!self.equals(own.coordinator())) {
            Optional<Outcome.Executed> failure = leave(run, self, run.room().key().value());
            if (failure.isPresent()) {
                return failure;
            }
            inGroup = new HashSet<>(Set.of(self));
        }
        Catalogue catalogue = states.catalogue();
        List<PlayerId> leavers = inGroup.stream().filter(player -> !wanted.contains(player))
            .sorted(Comparator.comparing(player -> label(catalogue, player))).toList();
        for (PlayerId leaver : leavers) {
            Optional<Outcome.Executed> failure = leave(run, leaver, label(catalogue, leaver));
            if (failure.isPresent()) {
                return failure;
            }
            inGroup.remove(leaver);
        }
        for (Catalogue.RoomEntry room : target) {
            if (!inGroup.contains(room.player())) {
                CallResult<Void> joined = transport.join(room.player(), self, run.callDeadline());
                if (joined instanceof CallResult.Failure<Void> failure) {
                    return Optional.of(DeviceOutcomes.failed(failure, GROUP_STEP + room.key()));
                }
            }
        }
        return Optional.empty();
    }

    private Optional<Outcome.Executed> leave(Run run, PlayerId player, String label) {
        CallResult<Void> left = transport.leave(player, run.callDeadline());
        return left instanceof CallResult.Failure<Void> failure
            ? Optional.of(DeviceOutcomes.failed(failure, GROUP_STEP + label)) : Optional.empty();
    }

    private static String label(Catalogue catalogue, PlayerId player) {
        return catalogue.roomOf(player).map(room -> room.key().value()).orElse(player.hashed());
    }
}
