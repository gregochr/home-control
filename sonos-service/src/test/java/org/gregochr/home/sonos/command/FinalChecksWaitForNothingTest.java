package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The final checks of a write or a pause wait for nothing (docs/PLAN.md step 9, Codex on PR #153). The queues' registry
 * is a monitor, and a ledger call that looks a queue up takes it, so a check that makes one can block after the
 * checks before it passed, and what they found can be out of date when it returns. Each test holds that monitor from
 * the test's own thread for the whole of the checks: a check that needed it would not finish until the test let go of
 * it, which the test waits for, so it would fail (by timeout) rather than pass by luck of the schedule.
 */
class FinalChecksWaitForNothingTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    /** What lands while the final checks are being made. */
    enum Lands {
        /** A command writes the room (an override). */
        OVERRIDE,
        /** The ramp is cancelled. */
        CANCEL
    }

    private SonosRig rig;
    private CommandId rampId;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2);
        rig.sonos.volumeOf(1, 40);
        rig.sonos.volumeOf(2, 40);
        rig.sonos.report(1, Bodies.volume(40));
        rig.sonos.report(2, Bodies.volume(40));
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    private RampView install(String body) {
        String lounge = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        rampId = rig.commands.ramp(lounge, Bodies.json(body), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        return rig.queues.ledger().ramp(rig.room(1)).orElseThrow();
    }


    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static <T> CompletableFuture<T> onAnotherThread(HouseholdLocks.Body<T> body, HouseholdLocks locks) {
        CompletableFuture<T> done = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                done.complete(locks.underTopologyRead(HeldLock.deadline(), body));
            } catch (InterruptedException | HouseholdLocks.LockWaitException | RuntimeException e) {
                done.completeExceptionally(e);
            }
        });
        return done;
    }

    private List<String> volumeCalls() {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("setVolume(")).toList();
    }

    @ParameterizedTest
    @EnumSource(Lands.class)
    void aRampMembersChecksWaitForNothingSoAnOverrideOrCancelThatLandsWhileTheMonitorIsHeldStopsTheWrite(Lands lands)
        throws Exception {
        RampView view = install(LINEAR);
        CountDownLatch aimed = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        CommandLedger ledger = HookedLedger.of(rig.queues.ledger(), "pointAimed", () -> {
            aimed.countDown();
            await(go);
        }, null);
        RampPoint point = RampPoint.of(view.id(), view.startTick(), RampPoint.Kind.STEP);
        GroupTarget target = GroupTarget.keyed(rig.states.catalogue().roomOf(FakeIds.player(2)).orElseThrow());
        Group planned = rig.sonos.topology().orElseThrow().groupOf(FakeIds.player(2)).orElseThrow();
        RampMember member = new RampMember(ledger, point, rig.room(1), view, Optional.of(rig.room(2)), 38);
        Run run = HookedLedger.runFor(rig, ledger);
        MemberWrite writes = new MemberWrite(rig.locks, rig.sonos);

        CompletableFuture<MemberWrite.Result> done = onAnotherThread(
            () -> writes.write(run, Optional.of(planned), target, member, true), rig.locks);
        await(aimed);
        synchronized (rig.queues) {
            switch (lands) {
                case OVERRIDE -> rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, Long.MAX_VALUE / 2);
                case CANCEL -> {
                    rig.queues.ledger().cancelInstalledRamp(rig.room(1), view.id(), CancelReason.OVERRIDDEN, null,
                        OptionalLong.empty());
                    assertThat(rig.queues.ledger().ramp(rig.room(1))).as("the cancel has landed").isEmpty();
                }
            }
            go.countDown();
            // Still holding the monitor: a check that looked a queue up would not return until it is let go.
            assertThat(done.get(TestPatience.SECONDS, TimeUnit.SECONDS).kind()).isEqualTo(switch (lands) {
                case OVERRIDE -> MemberWrite.Kind.SKIPPED;
                case CANCEL -> MemberWrite.Kind.GONE;
            });
        }

        assertThat(volumeCalls()).isEmpty();
    }

    @Test
    void aMemberWrittenByACommandChecksWaitForNothingSoANewerWriteThatLandsWhileTheMonitorIsHeldStopsTheWrite()
        throws Exception {
        CountDownLatch prepared = new CountDownLatch(1);
        CountDownLatch go = new CountDownLatch(1);
        // The command's sequence is the last thing the member finds before its checks; the command here is not one
        // the queues know, so it is given one.
        CommandLedger ledger = HookedLedger.of(rig.queues.ledger(), "sequenceOf", () -> {
            prepared.countDown();
            await(go);
        }, OptionalLong.of(1));
        GroupTarget target = GroupTarget.keyed(rig.states.catalogue().roomOf(FakeIds.player(2)).orElseThrow());
        Group planned = rig.sonos.topology().orElseThrow().groupOf(FakeIds.player(2)).orElseThrow();
        Run run = HookedLedger.runFor(rig, ledger);
        MemberWrite writes = new MemberWrite(rig.locks, rig.sonos);
        MemberWrite.Member member = MemberWrite.ofCommand(run, target, 30);

        CompletableFuture<MemberWrite.Result> done = onAnotherThread(
            () -> writes.write(run, Optional.of(planned), target, member, true), rig.locks);
        await(prepared);
        synchronized (rig.queues) {
            rig.queues.ledger().recordApplied(rig.room(2), SonosKinds.VOLUME, 2L);
            go.countDown();
            assertThat(done.get(TestPatience.SECONDS, TimeUnit.SECONDS).kind()).isEqualTo(MemberWrite.Kind.SKIPPED);
        }

        assertThat(volumeCalls()).isEmpty();
    }
}
