package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Every place {@link MemberWrite} can wait or block (the member's write lock W, and the caller's blocking aim,
 * which for a ramp takes its queue's lock), with the group regrouped, or the ramp cancelled, during that wait. The
 * rule is that the last check is made after the last wait, so a write is never sent after a wait that outdated its
 * checks.
 */
class MemberWriteWaitsTest {

    private static final PlayerId TWO = FakeIds.player(2);

    /** Where the write waits. */
    enum Wait {
        /** The member's write lock W. */
        WRITE_LOCK,
        /** The caller's aim, which waits on a queue's lock. */
        AIM
    }

    /** What happens during the wait. */
    enum Event {
        /** Nothing: a control that shows the write is made when no check fails. */
        NONE,
        /** A regroup is published by the link, with no lock. */
        REGROUP,
        /** The ramp is cancelled (or deleted), with no lock the write holds. */
        CANCEL
    }

    private SonosRig rig;
    private Run run;
    private MemberWrite writes;
    private GroupTarget target;
    private Group planned;

    @BeforeEach
    void start() {
        rig = SonosRig.grouped(1, 2, 3);
        writes = new MemberWrite(rig.locks, rig.sonos);
        run = HeldLock.runFor(rig, 1);
        target = GroupTarget.keyed(rig.states.catalogue().roomOf(TWO).orElseThrow());
        planned = rig.sonos.topology().orElseThrow().groupOf(TWO).orElseThrow();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private void happen(Event event, AtomicBoolean cancelled) {
        switch (event) {
            case REGROUP -> rig.sonos.publish(Topologies.groups(50, new int[] {1, 3}, new int[] {2}));
            case CANCEL -> cancelled.set(true);
            case NONE -> { }
        }
    }

    /** A member that is a ramp's: its aim is the blocking step, and the ramp is cancelled when {@code cancelled}. */
    private MemberWrite.Member member(Runnable onAim, AtomicBoolean cancelled) {
        return new MemberWrite.Member() {
            @Override
            public void aim() {
                onAim.run();
            }

            @Override
            public boolean gone() {
                return cancelled.get();
            }

            @Override
            public boolean stale() {
                return false;
            }

            @Override
            public int volume() {
                return 30;
            }

            @Override
            public void written(CallResult<Void> result) {
                // a ramp records the write here; nothing to record
            }
        };
    }

    @ParameterizedTest
    @EnumSource(Event.class)
    void aWriteIsNeverSentOnceAWaitAtItsAimHasOutdatedItsChecks(Event event) throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        MemberWrite.Member member = member(() -> happen(event, cancelled), cancelled);

        MemberWrite.Result result = rig.locks.underTopologyRead(HeldLock.deadline(), () ->
            writes.write(run, Optional.of(planned), target, member, true));

        assertThat(result.kind()).isEqualTo(switch (event) {
            case NONE -> MemberWrite.Kind.WROTE;
            case REGROUP -> MemberWrite.Kind.REGROUPED;
            case CANCEL -> MemberWrite.Kind.GONE;
        });
        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).count())
            .isEqualTo(event == Event.NONE ? 1 : 0);
    }

    @ParameterizedTest
    @EnumSource(Event.class)
    void aWriteIsNeverSentOnceAWaitForTheWriteLockHasOutdatedItsChecks(Event event) throws Exception {
        AtomicBoolean cancelled = new AtomicBoolean();
        MemberWrite.Member member = member(() -> { }, cancelled);
        HeldLock lock = new HeldLock(rig.locks, (locks, deadline, body) ->
            locks.underTopologyRead(deadline, () -> locks.underVolumeWrite(TWO, deadline, body)));
        CompletableFuture<MemberWrite.Result> done = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                done.complete(rig.locks.underTopologyRead(HeldLock.deadline(), () ->
                    writes.write(run, Optional.of(planned), target, member, true)));
            } catch (InterruptedException | HouseholdLocks.LockWaitException | RuntimeException e) {
                done.completeExceptionally(e);
            }
        });
        Eventually.await("the write to wait for W", () -> rig.locks.probe().volumeWriteQueueLength(TWO) == 1);

        happen(event, cancelled);
        lock.close();

        assertThat(done.get(TestPatience.SECONDS, TimeUnit.SECONDS).kind()).isEqualTo(switch (event) {
            case NONE -> MemberWrite.Kind.WROTE;
            case REGROUP -> MemberWrite.Kind.REGROUPED;
            case CANCEL -> MemberWrite.Kind.GONE;
        });
        assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).count())
            .isEqualTo(event == Event.NONE ? 1 : 0);
    }

    @Test
    void aCheckThatWritesNothingNeverAimsAndSoNeverWaitsOnTheQueue() throws Exception {
        AtomicBoolean aimed = new AtomicBoolean();
        MemberWrite.Member member = member(() -> aimed.set(true), new AtomicBoolean());

        MemberWrite.Result result = rig.locks.underTopologyRead(HeldLock.deadline(), () ->
            writes.write(run, Optional.of(planned), target, member, false));

        assertThat(result.kind()).isEqualTo(MemberWrite.Kind.CHECKED);
        assertThat(aimed).isFalse();
    }
}
