package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.RampPump;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A play that sets a volume writes the volume of its room's group. When the link's cache has no usable group for the
 * room (it has left the topology, or its group has no coordinator that can be reached) there is nothing to sweep or
 * wait for, but the play still overrides the ramp that tracks its room, and it ends at once with the outcome any
 * command gives for that, before it takes a lock or writes anything.
 */
class PlayVolumeUnusableGroupTest {

    private static final String LINEAR = """
        {"rampKey":"sleep-1","curve":"linear","from":40,"to":20,"durationMs":20000}""";

    private SonosRig rig;
    private CommandId ramp;

    @BeforeEach
    void start() {
        rig = SonosRig.ramping(1, 2, 3);
        for (int room = 1; room <= 3; room++) {
            rig.sonos.volumeOf(room, 40);
            rig.sonos.report(room, Bodies.volume(40));
        }
        String key = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();
        ramp = rig.commands.ramp(key, Bodies.json(LINEAR), SonosRig.CLIENT);
        Eventually.await("the ramp to be installed", () -> rig.queues.ledger().ramp(rig.room(1)).isPresent());
        RampPump.awaitTracked(rig, 1);
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aPlayWithAVolumeInAGroupWithNoCoordinatorEndsOfflineAndStillEndsTheRampOnItsRoom() throws Exception {
        Topology flat = Topologies.grouped(5, 1, 2, 3);
        rig.sonos.publish(new Topology(flat.players(), List.of(new Group(null, flat.groups().get(0).members())),
            flat.nonRooms(), flat.vanished(), 5));

        Outcome outcome = rig.runQueued(2, new FavouriteSpec("fav_a", "FV:1", null, 30));

        assertThat(problem(outcome).extensions()).containsEntry("reason", "no-coordinator");
        assertThat(rig.sonos.calls()).as("it ended before any lock was taken or any read made")
            .noneMatch(call -> call.startsWith("setVolume(") || call.startsWith("playFavourite(")
                || call.startsWith("readTopology("));
        assertThat(rig.await(ramp).outcome()).isInstanceOfSatisfying(Outcome.Cancelled.class,
            cancelled -> assertThat(cancelled.reason()).isEqualTo(CancelReason.OVERRIDDEN));
    }
}
