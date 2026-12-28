package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Every place {@link CoordinatorHold} can wait or block, with the room regrouped (and, for a ramp's pause, the ramp
 * cancelled) during that wait. The rule is that the last check is made after the last wait, so each time the send is
 * either made on the coordinator the room has by then, or not made at all; a send to the coordinator the room had
 * before the wait is the failure. The topology is a cell the test sets, and the transport only answers.
 */
class CoordinatorHoldWaitsTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId THREE = FakeIds.player(3);
    private static final CallResult<Void> OK = new CallResult.Ok<>(null);

    /** Where the hold waits. */
    enum Wait {
        /** The coordinator's lock C, taken by the hold. */
        COORDINATOR_LOCK,
        /** The speaker's state, read before a play-or-pause. */
        STATE_READ,
        /** The household, read directly for the retry after a refusal. */
        DIRECT_READ
    }

    private SonosRig rig;
    private Run run;
    private SonosTransport transport;
    private CoordinatorHold hold;
    private final AtomicReference<Optional<Topology>> topology = new AtomicReference<>();

    @BeforeEach
    void start() {
        rig = SonosRig.of(1, 2, 3);
        transport = mock(SonosTransport.class);
        hold = new CoordinatorHold(rig.locks, transport);
        run = HeldLock.runFor(rig, 1);
        topology.set(coordinatedBy(1));
        when(transport.topology()).thenAnswer(call -> topology.get());
        for (PlayerId player : new PlayerId[] {ONE, FakeIds.player(2), THREE}) {
            when(transport.play(eq(player), notNull())).thenReturn(OK);
            when(transport.pause(eq(player), notNull())).thenReturn(OK);
            when(transport.transportInfo(eq(player), notNull())).thenAnswer(call -> {
                stateRead.run();
                return new CallResult.Ok<>(TransportState.PLAYING);
            });
        }
    }

    private Runnable stateRead = () -> { };

    @AfterEach
    void stop() {
        rig.close();
    }

    private static Optional<Topology> coordinatedBy(int coordinator) {
        int[] members = new int[3];
        members[0] = coordinator;
        int next = 1;
        for (int number = 1; number <= 3; number++) {
            if (number != coordinator) {
                members[next++] = number;
            }
        }
        return Optional.of(Topologies.groups(1, members));
    }

    private static HeldLock coordinatorLockHeld(HouseholdLocks locks) throws InterruptedException {
        return new HeldLock(locks, (held, deadline, body) -> held.underCoordinator(ONE, deadline, body));
    }

    @ParameterizedTest
    @EnumSource(Wait.class)
    void aTransportCallIsNeverSentToTheCoordinatorTheRoomHadBeforeTheWait(Wait wait) throws Exception {
        CompletableFuture<CoordinatorHold.Result<CallResult<Void>>> sent = new CompletableFuture<>();
        TransportSpec.Action action = wait == Wait.STATE_READ ? TransportSpec.Action.PLAYPAUSE
            : TransportSpec.Action.PLAY;
        CoordinatorHold.Source source = wait == Wait.DIRECT_READ ? CoordinatorHold.Source.DIRECT
            : CoordinatorHold.Source.CACHE;
        when(transport.readTopology(eq(ONE), notNull())).thenAnswer(call -> {
            topology.set(coordinatedBy(3));
            return new CallResult.Ok<>(topology.get().orElseThrow());
        });
        stateRead = () -> topology.set(coordinatedBy(3));
        try (HeldLock lock = wait == Wait.COORDINATOR_LOCK ? coordinatorLockHeld(rig.locks) : null) {
            Thread worker = Thread.ofVirtual().start(() -> {
                try {
                    sent.complete(hold.transport(run, ONE, source, HeldLock.deadline(), action,
                        CoordinatorHold.Sending.NONE));
                } catch (InterruptedException | HouseholdLocks.LockWaitException | RuntimeException e) {
                    sent.completeExceptionally(e);
                }
            });
            if (lock != null) {
                Eventually.await("the hold to wait for C", () -> rig.locks.probe().coordinatorQueueLength(ONE) == 1);
                topology.set(coordinatedBy(3));
                lock.close();
            }
            assertThat(sent.get(TestPatience.SECONDS, TimeUnit.SECONDS).value()).isEqualTo(OK);
            worker.join();
        }

        verify(transport, never()).play(eq(ONE), notNull());
        verify(transport, never()).pause(eq(ONE), notNull());
        if (wait == Wait.STATE_READ) {
            verify(transport).pause(eq(THREE), notNull());
        } else {
            verify(transport).play(eq(THREE), notNull());
        }
    }

    @Test
    void aDirectRunsPlayOrPauseNeverChecksAgainstTheStaleCacheAfterItsStateRead() throws Exception {
        // The cache says player 1 coordinates and never changes: it is what a refusal proved stale.
        when(transport.readTopology(eq(ONE), notNull())).thenAnswer(call ->
            new CallResult.Ok<>(coordinatedBy(3).orElseThrow()));

        CoordinatorHold.Result<CallResult<Void>> sent = hold.transport(run, THREE, CoordinatorHold.Source.DIRECT,
            HeldLock.deadline(), TransportSpec.Action.PLAYPAUSE, CoordinatorHold.Sending.NONE);

        assertThat(sent.failure()).isNull();
        assertThat(sent.value()).isEqualTo(OK);
        verify(transport).pause(eq(THREE), notNull());
        verify(transport, never()).pause(eq(ONE), notNull());
        verify(transport, never()).play(eq(ONE), notNull());
        // The check before the state read and the check after it are both direct reads, and the pause follows the
        // second at once: dropping either read, or putting the cache in its place, breaks this order.
        var order = inOrder(transport);
        order.verify(transport).readTopology(eq(ONE), notNull());
        order.verify(transport).transportInfo(eq(THREE), notNull());
        order.verify(transport).readTopology(eq(ONE), notNull());
        order.verify(transport).pause(eq(THREE), notNull());
        verify(transport, times(2)).readTopology(eq(ONE), notNull());
        verify(transport, never()).topology();
    }

    @Test
    void aTransportCallIsSentToTheCoordinatorWhenNothingChangesDuringTheWaits() throws Exception {
        assertThat(hold.transport(run, ONE, CoordinatorHold.Source.CACHE, HeldLock.deadline(),
            TransportSpec.Action.PLAYPAUSE, CoordinatorHold.Sending.NONE).value()).isEqualTo(OK);

        verify(transport).pause(eq(ONE), notNull());
    }

    @Test
    void aPauseWhoseCommitWaitsOnTheRampsQueueIsNotSentWhenTheGroupChangedMeanwhile() throws Exception {
        var planned = topology.get().orElseThrow().groupOf(ONE).orElseThrow();

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, planned, () -> false, () -> {
            topology.set(coordinatedBy(3));
            return true;
        }, () -> false);

        assertThat(result.value().skipped()).isEqualTo(CoordinatorHold.Skipped.REGROUPED);
        verify(transport, never()).pause(eq(ONE), notNull());
        verify(transport, never()).pause(eq(THREE), notNull());
    }

    @Test
    void aPauseWhoseCommitWaitsOnTheRampsQueueIsNotSentWhenTheRampWasCancelledMeanwhile() throws Exception {
        var planned = topology.get().orElseThrow().groupOf(ONE).orElseThrow();

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, planned, () -> false, () -> false,
            () -> false);

        assertThat(result.value().skipped()).isEqualTo(CoordinatorHold.Skipped.COMMIT_REFUSED);
        verify(transport, never()).pause(eq(ONE), notNull());
    }

    @Test
    void aPauseWhoseCommitWaitsOnTheRampsQueueIsNotSentWhenTheRoomWasSeenStoppedMeanwhile() throws Exception {
        var planned = topology.get().orElseThrow().groupOf(ONE).orElseThrow();
        AtomicBoolean stopped = new AtomicBoolean();

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, planned, stopped::get, () -> {
            stopped.set(true);
            return true;
        }, () -> false);

        assertThat(result.value().skipped()).isEqualTo(CoordinatorHold.Skipped.STOPPED);
        verify(transport, never()).pause(eq(ONE), notNull());
    }

    @Test
    void aPauseWaitingForCIsNotSentOrCommittedWhenTheGroupChangedWhileItWaited() throws Exception {
        var planned = topology.get().orElseThrow().groupOf(ONE).orElseThrow();
        CompletableFuture<CoordinatorHold.Result<CoordinatorHold.Paused>> done = new CompletableFuture<>();
        AtomicBoolean committed = new AtomicBoolean();
        try (HeldLock lock = coordinatorLockHeld(rig.locks)) {
            Thread.ofVirtual().start(() -> {
                try {
                    done.complete(hold.pause(run, planned, () -> false, () -> {
                        committed.set(true);
                        return true;
                    }, () -> false));
                } catch (InterruptedException | HouseholdLocks.LockWaitException | RuntimeException e) {
                    done.completeExceptionally(e);
                }
            });
            Eventually.await("the pause to wait for C", () -> rig.locks.probe().coordinatorQueueLength(ONE) == 1);
            topology.set(coordinatedBy(3));
            lock.close();
            assertThat(done.get(TestPatience.SECONDS, TimeUnit.SECONDS).failure())
                .isEqualTo(DeviceOutcomes.groupChanged());
        }

        assertThat(committed).as("a group that changed while it waited for C is cancelled, not committed").isFalse();
        verify(transport, never()).pause(eq(ONE), notNull());
    }
}
