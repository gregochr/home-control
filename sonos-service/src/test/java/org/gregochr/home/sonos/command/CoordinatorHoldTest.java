package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.notNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The coordinator's lock, taken for a room whose group the link can change at any moment: each time the lock is held
 * the room's group is read again, and a room that has moved is followed, a bounded number of times. The transport is
 * scripted, so every read answers what the test says, in order.
 */
class CoordinatorHoldTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);
    private static final CallResult<Void> OK = new CallResult.Ok<>(null);

    private SonosRig rig;
    private Run run;
    private SonosTransport transport;
    private CoordinatorHold hold;

    @BeforeEach
    void start() {
        rig = SonosRig.of(1, 2, 3);
        transport = mock(SonosTransport.class);
        hold = new CoordinatorHold(rig.locks, transport);
        ResourceId resource = rig.room(1);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger());
        run = Run.of(new QueuedCommand(new TransportSpec(TransportSpec.Action.PLAY),
            new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(ONE).orElseThrow());
        for (PlayerId player : List.of(ONE, TWO, THREE)) {
            when(transport.play(eq(player), notNull())).thenReturn(OK);
            when(transport.pause(eq(player), notNull())).thenReturn(OK);
        }
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /** A topology in which player 1's group is coordinated by the given player. */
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

    private Deadline deadline() {
        return Deadline.after(Ticker.system(), Duration.ofSeconds(5));
    }

    private CoordinatorHold.Result<CallResult<Void>> play(PlayerId first, CoordinatorHold.Source source)
        throws Exception {
        return hold.transport(run, first, source, deadline(), TransportSpec.Action.PLAY, CoordinatorHold.Sending.NONE);
    }

    @Test
    void aRoomStillWithItsCoordinatorIsSentToIt() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(2));

        assertThat(play(TWO, CoordinatorHold.Source.CACHE).value()).isEqualTo(OK);

        verify(transport).play(eq(TWO), notNull());
    }

    @Test
    void aRoomThatMovedIsFollowedToItsNewCoordinatorOnTheSecondAttempt() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(3), coordinatedBy(3));

        assertThat(play(TWO, CoordinatorHold.Source.CACHE).value()).isEqualTo(OK);

        verify(transport).play(eq(THREE), notNull());
        verify(transport, never()).play(eq(TWO), notNull());
    }

    @Test
    void aRoomThatMovedTwiceIsFollowedOnTheThirdAttempt() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(3), coordinatedBy(2), coordinatedBy(2));

        assertThat(play(TWO, CoordinatorHold.Source.CACHE).value()).isEqualTo(OK);

        verify(transport).play(eq(TWO), notNull());
        verify(transport, never()).play(eq(THREE), notNull());
    }

    @Test
    void aRoomThatKeepsMovingIsFollowedThreeTimesAndThenNothingIsSent() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(3), coordinatedBy(2), coordinatedBy(3));

        CoordinatorHold.Result<CallResult<Void>> result = play(TWO, CoordinatorHold.Source.CACHE);

        assertThat(result.value()).isNull();
        assertThat(result.failure()).isEqualTo(DeviceOutcomes.groupChanged());
        verify(transport, never()).play(eq(TWO), notNull());
        verify(transport, never()).play(eq(THREE), notNull());
    }

    @Test
    void aRoomThatLeftTheTopologyIsGoneAndNothingIsSent() throws Exception {
        when(transport.topology()).thenReturn(Optional.empty());

        assertThat(play(TWO, CoordinatorHold.Source.CACHE).failure()).isEqualTo(DeviceOutcomes.gone());

        verify(transport, never()).play(eq(TWO), notNull());
    }

    @Test
    void aGroupWithNoCoordinatorHasNoCoordinatorAndNothingIsSent() throws Exception {
        Topology flat = Topologies.grouped(1, 1, 2, 3);
        when(transport.topology()).thenReturn(Optional.of(new Topology(flat.players(),
            List.of(new Group(null, flat.groups().get(0).members())), flat.nonRooms(), flat.vanished(), 1)));

        assertThat(play(TWO, CoordinatorHold.Source.CACHE).failure()).isEqualTo(DeviceOutcomes.noCoordinator());

        verify(transport, never()).play(eq(TWO), notNull());
    }

    @Test
    void theRetrySourceReadsTheHouseholdDirectlyAndNeverTheCache() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(2));
        when(transport.readTopology(eq(ONE), notNull())).thenReturn(new CallResult.Ok<>(coordinatedBy(3).get()));

        assertThat(play(TWO, CoordinatorHold.Source.DIRECT).value()).isEqualTo(OK);

        verify(transport, never()).topology();
        verify(transport).play(eq(THREE), notNull());
        verify(transport, never()).play(eq(TWO), notNull());
    }

    @Test
    void theRetrySourceFollowsTheRoomOnceAndThenEndsAsAGroupChange() throws Exception {
        when(transport.readTopology(eq(ONE), notNull())).thenReturn(new CallResult.Ok<>(coordinatedBy(3).get()),
            new CallResult.Ok<>(coordinatedBy(2).get()));

        CoordinatorHold.Result<CallResult<Void>> result = play(TWO, CoordinatorHold.Source.DIRECT);

        assertThat(result.failure()).isEqualTo(DeviceOutcomes.groupChanged());
        verify(transport, never()).play(eq(TWO), notNull());
        verify(transport, never()).play(eq(THREE), notNull());
    }

    @Test
    void aDirectReadThatFailsIsTheFailureAndNothingIsSent() throws Exception {
        CallResult.Failure<Topology> failure = new CallResult.TimedOut<>(Step.READ_TOPOLOGY);
        when(transport.readTopology(eq(ONE), notNull())).thenReturn(failure);

        assertThat(play(TWO, CoordinatorHold.Source.DIRECT).failure()).isEqualTo(DeviceOutcomes.failed(failure));

        verify(transport, never()).play(eq(TWO), notNull());
    }

    private Group group(int coordinator) {
        return coordinatedBy(coordinator).orElseThrow().groupOf(ONE).orElseThrow();
    }

    @Test
    void aPausePinnedToTheGroupItCheckedIsSentWhenTheGroupIsStillThatOneAndTheCommitIsTaken() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(1));
        AtomicBoolean committed = new AtomicBoolean();

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, group(1), () -> false, () -> {
            committed.set(true);
            return true;
        }, () -> false);

        assertThat(result.value().skipped()).isEqualTo(CoordinatorHold.Skipped.NONE);
        assertThat(committed).isTrue();
        verify(transport).pause(eq(ONE), notNull());
    }

    @Test
    void aPausePinnedToAGroupThatChangedIsNotSentAndTheCommitIsNotTaken() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(3));
        AtomicBoolean committed = new AtomicBoolean();

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, group(1), () -> false, () -> {
            committed.set(true);
            return true;
        }, () -> false);

        assertThat(result.failure()).isEqualTo(DeviceOutcomes.groupChanged());
        assertThat(committed).as("a group that changed before the commit is cancelled, not committed").isFalse();
        verify(transport, never()).pause(eq(ONE), notNull());
    }

    @Test
    void aPauseForARoomSeenStoppedMeanwhileIsNotSentAndTheCommitIsNotTaken() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(1));
        AtomicBoolean committed = new AtomicBoolean();

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, group(1), () -> true, () -> {
            committed.set(true);
            return true;
        }, () -> false);

        assertThat(result.value().skipped()).isEqualTo(CoordinatorHold.Skipped.STOPPED);
        assertThat(committed).isFalse();
        verify(transport, never()).pause(eq(ONE), notNull());
    }

    @Test
    void aPauseWhoseCommitIsRefusedBecauseTheRampWasCancelledIsNotSent() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(1));

        CoordinatorHold.Result<CoordinatorHold.Paused> result = hold.pause(run, group(1), () -> false, () -> false,
            () -> false);

        assertThat(result.value().skipped()).isEqualTo(CoordinatorHold.Skipped.COMMIT_REFUSED);
        verify(transport, never()).pause(eq(ONE), notNull());
    }
}
