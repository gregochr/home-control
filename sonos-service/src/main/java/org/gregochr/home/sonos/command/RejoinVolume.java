package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.Catalogue;

/**
 * The volume step of a restart after a speaker rejoined its pair (docs/STEP-11.md 11.3): the room is read under its
 * volume-write lock, through {@link MemberWrite}, and written only if it is louder than the lower of the old speaker's
 * volume and its own cap. It is never raised.
 */
final class RejoinVolume {

    /**
     * Why nothing may be started.
     *
     * @param result what becomes of the reload
     * @param failure the failed call, or null if none was
     */
    record Unmade(ReloadSpec.Result result, CallResult.Failure<?> failure) {
    }

    /** One member write: the read under the lock, and the level to write. */
    private final class Lower implements MemberWrite.Member {

        private final Run run;
        private final Rejoin rejoin;
        private final GroupTarget target;
        private CallResult<Integer> current;

        private Lower(Run run, Rejoin rejoin, GroupTarget target) {
            this.run = run;
            this.rejoin = rejoin;
            this.target = target;
        }

        @Override
        public void prepare() {
            current = transport.volume(target.player(), run.callDeadline());
        }

        @Override
        public boolean gone() {
            return !rejoin.holds();
        }

        @Override
        public boolean stale() {
            return !(current instanceof CallResult.Ok<Integer> ok)
                || ok.value() <= Math.min(rejoin.volume(), target.cap());
        }

        @Override
        public int volume() {
            return rejoin.volume();
        }

        @Override
        public void written(CallResult<Void> result) {
            // Nothing records it: the reload is not a command that sets a volume, so it overrides none.
        }
    }

    private final SonosTransport transport;
    private final MemberWrite members;

    RejoinVolume(HouseholdLocks locks, SonosTransport transport) {
        this.transport = transport;
        this.members = new MemberWrite(locks, transport);
    }

    /**
     * Turns the room down, if it must be.
     *
     * @param run the reload, with the coordinator's lock held
     * @param rejoin the claim
     * @param room the coordinator's room, if it has a key
     * @param group the coordinator's group as just read
     * @return why nothing may be started, or empty to go on
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if the volume-write lock is not free in time
     */
    Optional<Unmade> turnDown(Run run, Rejoin rejoin, Optional<Catalogue.RoomEntry> room, Group group)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        Optional<Unmade> skipped = Optional.of(new Unmade(ReloadSpec.Result.SKIPPED, null));
        if (room.isEmpty()) {
            return skipped;
        }
        GroupTarget target = GroupTarget.keyed(room.get());
        Lower lower = new Lower(run, rejoin, target);
        MemberWrite.Result written = members.write(run, Optional.of(group), target, lower, true);
        return switch (written.kind()) {
            case WROTE -> failed(written.call());
            case SKIPPED -> failed(lower.current);
            case GONE, REGROUPED, CHECKED -> skipped;
        };
    }

    private static Optional<Unmade> failed(CallResult<?> call) {
        return call instanceof CallResult.Failure<?> failure
            ? Optional.of(new Unmade(ReloadSpec.Result.FAILED, failure)) : Optional.empty();
    }
}
