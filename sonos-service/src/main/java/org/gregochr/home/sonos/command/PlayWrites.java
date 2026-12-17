package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.state.CancelReason;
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

    /**
     * What waiting for the older volume commands came to.
     *
     * @param waited the players of the room's group that the wait covered (checked again under T write), empty when
     *     there is nothing to check (no volume, or named members)
     * @param unusable why the room's group cannot be used, so the play ends at once, or null
     */
    record Older(Set<PlayerId> waited, Outcome.Failed unusable) {
    }

    private final SonosTransport transport;
    private final RoomStates states;
    private final TopologyWork work;
    private final HouseholdLocks locks;
    private final SonosRamps ramps;
    private final MemberWrite memberWrites;

    PlayWrites(SonosTransport transport, RoomStates states, TopologyWork work, HouseholdLocks locks,
               SonosRamps ramps) {
        this.ramps = ramps;
        this.memberWrites = new MemberWrite(locks, transport);
        this.transport = transport;
        this.states = states;
        this.work = work;
        this.locks = locks;
    }

    /**
     * Before any lock is taken: waits for the older set-volume commands that a worker already took on the rooms the
     * play will write, as a group volume does, holding no lock, for no longer than ten seconds and the command's
     * deadline. Nothing queued is removed here: a room the sequence never reaches keeps its queued commands. The
     * answer is the players of the room's group that the wait covered, which the write phase checks again under T
     * write; it is empty when there is nothing to check (no volume, named members, or an unreadable group).
     * A command a worker dequeues after the wait still orders behind T, so it cannot overwrite the play's volume
     * unless it was already past T read when the wait ended (the same window as a group volume's).
     */
    Older awaitOlderVolumes(Run run, PlaySpec spec) throws InterruptedException {
        if (spec.volume() == null) {
            return new Older(Set.of(), null);
        }
        CommandLedger ledger = run.context().ledger();
        // The ramp that tracks this room ends whatever the group looks like: the play writes this room's volume.
        ramps.cancelCovering(ledger, run.room().resource(), run, CancelReason.OVERRIDDEN);
        RoomStates.Published published = states.published();
        Catalogue catalogue = published.catalogue();
        Optional<Group> group = transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
        if (spec.members() == null) {
            // The group volume ends here too when the room's group cannot be used, before anything is swept or written.
            Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
            if (unusable.isPresent()) {
                return new Older(Set.of(), unusable.get());
            }
        }
        List<GroupTarget> targets = spec.members() == null
            ? GroupTarget.of(group.orElseThrow(), published, states.maxVolume())
            : named(run, spec, catalogue);
        // A play that sets a volume ends every ramp that tracks a room it will write, before any lock is taken.
        for (GroupTarget target : targets) {
            if (target.resource().isPresent()) {
                ramps.cancelCovering(ledger, target.resource().get(), run, CancelReason.OVERRIDDEN);
            }
        }
        List<OlderCommands.Older> older = new ArrayList<>();
        for (GroupTarget target : targets) {
            target.resource().ifPresent(resource -> ledger
                .runningBefore(resource, SonosKinds.VOLUME, run.command().id())
                .ifPresent(command -> older.add(new OlderCommands.Older(resource, command))));
        }
        OlderCommands.await(ledger, older, OlderCommands.limit(run.lockDeadline()));
        return new Older(spec.members() == null ? Set.copyOf(group.orElseThrow().members()) : Set.of(), null);
    }

    /** This room and each named member that has a key, which is where their commands queue. */
    private static List<GroupTarget> named(Run run, PlaySpec spec, Catalogue catalogue) {
        List<GroupTarget> targets = new ArrayList<>(List.of(GroupTarget.keyed(run.room())));
        for (String key : spec.members()) {
            catalogue.room(ResourceKey.of(key)).ifPresent(room -> targets.add(GroupTarget.keyed(room)));
        }
        return targets;
    }

    Written write(Run run, PlaySpec spec, Set<PlayerId> waited) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        List<PlayerId> volumeSet = new ArrayList<>();
        Written written = steps(run, spec, waited, volumeSet);
        if (written.failure() != null && !written.published()) {
            release(run, volumeSet);
        }
        return written;
    }

    /**
     * After a failure that published nothing: the rooms whose volume had been written still get their settling cleared
     * and their volume read again, so state shows what the speakers now have.
     */
    private void release(Run run, List<PlayerId> volumeSet) {
        Catalogue catalogue = states.catalogue();
        for (PlayerId player : volumeSet) {
            catalogue.roomOf(player).ifPresent(room -> run.context().ledger()
                .clearSettling(room.resource(), SonosKinds.VOLUME_AND_GROUPING));
            transport.refresh(player, EventService.RENDERING_CONTROL);
        }
    }

    private Written steps(Run run, PlaySpec spec, Set<PlayerId> waited, List<PlayerId> volumeSet)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        PlayerId self = run.room().player();
        TopologyWork.Read first = work.fresh(run);
        if (first.failure() != null) {
            return Written.failed(first.failure());
        }
        Topology before = first.topology();
        Optional<Group> seen = before.groupOf(self);
        Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(seen);
        if (unusable.isPresent()) {
            return Written.failed(unusable.get());
        }
        Group own = seen.get();
        if (!waited.isEmpty() && !waited.equals(Set.copyOf(own.members()))) {
            return Written.failed(DeviceOutcomes.groupChanged());
        }
        Optional<List<GroupTarget>> target = target(run, spec, before, own);
        if (target.isEmpty()) {
            return Written.failed(DeviceOutcomes.unknown("member", "A member is no longer in the household"));
        }
        Optional<Outcome.Executed> failure = spec.volume() == null ? Optional.empty()
            : volumes(run, spec.volume(), target.get(), volumeSet);
        if (failure.isPresent()) {
            return Written.failed(failure.get());
        }
        if (spec.members() != null) {
            return regrouped(run, before, own, target.get(), volumeSet);
        }
        work.publish(run, before, before, volumeSet);
        return Written.played(own.coordinator());
    }

    private Written regrouped(Run run, Topology before, Group own, List<GroupTarget> target,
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

    /**
     * The members of the group the command makes: this room's whole group (every member the topology shows that the
     * catalogue has seen, a member with no key included, under the global cap), or this room and the named members,
     * by key.
     */
    private Optional<List<GroupTarget>> target(Run run, PlaySpec spec, Topology before, Group own) {
        if (spec.members() == null) {
            return Optional.of(GroupTarget.of(own, states.published(), states.maxVolume()));
        }
        Catalogue catalogue = states.catalogue();
        TreeMap<String, Catalogue.RoomEntry> rooms = new TreeMap<>();
        rooms.put(run.room().key().value(), run.room());
        for (String key : spec.members()) {
            Optional<Catalogue.RoomEntry> member = catalogue.room(ResourceKey.of(key))
                .filter(room -> before.player(room.player()).isPresent());
            if (member.isEmpty()) {
                return Optional.empty();
            }
            rooms.put(key, member.get());
        }
        return Optional.of(rooms.values().stream().map(GroupTarget::keyed).toList());
    }

    /**
     * Sets every target room to the volume, each capped at its own maximum; a fixed-volume room is skipped. A room's
     * queued set-volume commands are superseded just before its own write, so a room the sequence never reaches keeps
     * them. The sequence stops at the first failure; the rooms written so far are in {@code volumeSet}.
     */
    private Optional<Outcome.Executed> volumes(Run run, int volume, List<GroupTarget> target,
                                               List<PlayerId> volumeSet) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        CommandLedger ledger = run.context().ledger();
        for (GroupTarget room : target) {
            if (states.fixedVolume(room.player())) {
                LOG.info("Play volume skipped a fixed-volume room room={}", room.label());
                continue;
            }
            if (newerApplied(run, room)) {
                LOG.info("Play volume skipped a room a newer command already wrote room={}", room.label());
                continue;
            }
            // Superseding the queued commands takes a queue lock, so it stays outside W. The check above only spares
            // a room's queued commands; the one under W is the one that counts.
            room.resource().ifPresent(resource ->
                ledger.supersedeQueued(resource, SonosKinds.VOLUME, run.command().id()));
            Optional<CallResult<Void>> result = writeRoom(run, volume, room);
            if (result.isEmpty()) {
                continue;
            }
            if (result.get() instanceof CallResult.Failure<Void> failure) {
                return Optional.of(DeviceOutcomes.failed(failure, "volume/" + room.label()));
            }
            volumeSet.add(room.player());
        }
        return Optional.empty();
    }

    private static boolean newerApplied(Run run, GroupTarget room) {
        return room.resource().map(resource -> run.context().ledger().newerApplied(resource, SonosKinds.VOLUME,
            run.command().id())).orElse(false);
    }

    /**
     * One room's volume through {@link MemberWrite} under its own W (free here, since T is held for writing): the check
     * for a newer write, the device call and the record are one step. The group was read directly in this same hold,
     * so there is no cached group to compare with. Empty when a newer command already wrote the room.
     */
    private Optional<CallResult<Void>> writeRoom(Run run, int volume, GroupTarget room) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        CommandLedger ledger = run.context().ledger();
        MemberWrite.Result result = memberWrites.write(run, Optional.empty(), room, new MemberWrite.Member() {
            @Override
            public boolean stale() {
                return newerApplied(run, room);
            }

            @Override
            public int volume() {
                return volume;
            }

            @Override
            public void written(CallResult<Void> call) {
                if (!(call instanceof CallResult.Failure<Void>)) {
                    room.resource().ifPresent(resource ->
                        ledger.recordApplied(resource, SonosKinds.VOLUME, run.command().id()));
                }
            }
        }, true);
        return result.kind() == MemberWrite.Kind.WROTE ? Optional.of(result.call()) : Optional.empty();
    }

    /**
     * Makes this room the coordinator of exactly the wanted rooms: it leaves its group if it is not a coordinator,
     * then each unlisted member of its group leaves, then each listed room not yet in its group joins it. A listed
     * room that was another group's coordinator leaves that group by joining this one (docs/PLAN.md section 5.4).
     */
    private Optional<Outcome.Executed> regroup(Run run, Group own, List<GroupTarget> target,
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
        for (GroupTarget room : target) {
            if (!inGroup.contains(room.player())) {
                CallResult<Void> joined = transport.join(room.player(), self, run.callDeadline());
                if (joined instanceof CallResult.Failure<Void> failure) {
                    return Optional.of(DeviceOutcomes.failed(failure, GROUP_STEP + room.label()));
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
