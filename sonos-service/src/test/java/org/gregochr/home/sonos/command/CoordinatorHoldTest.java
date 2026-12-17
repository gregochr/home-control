package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The coordinator's lock, taken for a room whose group the link can change at any moment: each time the lock is held
 * the room's coordinator is read again, and a room that has moved is followed, a bounded number of times. The
 * transport is scripted, so every read answers what the test says, in order.
 */
class CoordinatorHoldTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);

    private SonosRig rig;
    private Run run;
    private SonosTransport transport;

    @BeforeEach
    void start() {
        rig = SonosRig.of(1, 2, 3);
        transport = mock(SonosTransport.class);
        ResourceId resource = rig.room(1);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger());
        run = Run.of(new QueuedCommand(new TransportSpec(TransportSpec.Action.PLAY),
            new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(ONE).orElseThrow());
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /** A topology in which player 1's group is coordinated by the given player. */
    private static Optional<Topology> coordinatedBy(int coordinator) {
        int[] others = java.util.stream.IntStream.of(1, 2, 3).filter(number -> number != coordinator).toArray();
        int[] members = new int[3];
        members[0] = coordinator;
        System.arraycopy(others, 0, members, 1, 2);
        return Optional.of(Topologies.groups(1, members));
    }

    private Optional<PlayerId> under(PlayerId first, List<PlayerId> ran) throws Exception {
        return CoordinatorHold.under(rig.locks, transport, run, first, Deadline.after(Ticker.system(),
            Duration.ofSeconds(5)), on -> {
                ran.add(on);
                return on;
            });
    }

    @Test
    void aRoomStillWithItsCoordinatorRunsTheBodyOnIt() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(2));
        List<PlayerId> ran = new ArrayList<>();

        assertThat(under(TWO, ran)).contains(TWO);

        assertThat(ran).containsExactly(TWO);
    }

    @Test
    void aRoomThatMovedIsFollowedToItsNewCoordinator() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(3));
        List<PlayerId> ran = new ArrayList<>();

        assertThat(under(TWO, ran)).contains(THREE);

        assertThat(ran).containsExactly(THREE);
    }

    @Test
    void aRoomThatKeepsMovingIsFollowedAFewTimesAndThenTheBodyNeverRuns() throws Exception {
        when(transport.topology()).thenReturn(coordinatedBy(3), coordinatedBy(3), coordinatedBy(2),
            coordinatedBy(2), coordinatedBy(3), coordinatedBy(3));
        List<PlayerId> ran = new ArrayList<>();

        assertThat(under(TWO, ran)).isEmpty();

        assertThat(ran).isEmpty();
    }

    @Test
    void aRoomThatLeftTheTopologyRunsNothing() throws Exception {
        when(transport.topology()).thenReturn(Optional.empty());
        List<PlayerId> ran = new ArrayList<>();

        assertThat(under(TWO, ran)).isEmpty();

        assertThat(ran).isEmpty();
    }
}
