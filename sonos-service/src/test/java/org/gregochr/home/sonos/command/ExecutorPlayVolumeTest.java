package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.room.VolumeValue;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/** The deadlines of a play's device calls, and what a play's volume step does when it fails part way. */
class ExecutorPlayVolumeTest {

    private static FavouriteSpec favourite(List<String> members, Integer volume) {
        return new FavouriteSpec("fav_a", "FV:2/1", members, volume);
    }

    @Test
    void eachDeviceCallOfAFavouritePlayGetsItsOwnDeadlineWorkedOutJustBeforeTheCall() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            List<Deadline> seen = new ArrayList<>();
            Instant start = rig.clock.instant();
            rig.sonos.onCompoundPlay(deadlines -> {
                seen.add(deadlines.next());
                rig.clock.advance(Duration.ofSeconds(4));
                seen.add(deadlines.next());
            });

            rig.run(1, favourite(null, null));

            assertThat(seen.stream().map(rig.time::momentOf).toList())
                .containsExactly(start.plusSeconds(5), start.plusSeconds(9));
        }
    }

    @Test
    void eachDeviceCallOfAStreamPlayGetsItsOwnDeadlineAndNeverOneBeyondTheCommandsOwn() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            List<Deadline> seen = new ArrayList<>();
            Instant start = rig.clock.instant();
            rig.sonos.onCompoundPlay(deadlines -> {
                rig.clock.advance(Duration.ofSeconds(28));
                seen.add(deadlines.next());
            });

            rig.runUntil(1, new StreamSpec(StreamUrls.target("http://h.example.com/a", "T"), null, null),
                Duration.ofSeconds(30));

            assertThat(seen.stream().map(rig.time::momentOf).toList()).containsExactly(start.plusSeconds(30));
        }
    }

    @Test
    void aFailedVolumeLeavesTheQueuedSetVolumeOfARoomNeverReachedAlone() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2)) {
            rig.sonos.publish(Topologies.grouped(2, 1, 2));
            CommandId queued = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            rig.sonos.failNext(Step.SET_VOLUME, 1, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            Outcome outcome = rig.runEnqueued(1, favourite(null, 30));

            assertThat(outcome).isInstanceOf(Outcome.Failed.class);
            assertThat(rig.queues.status(queued).orElseThrow().phase()).isEqualTo(CommandStatus.Phase.QUEUED);
            assertThat(rig.sonos.calls()).doesNotContain("setVolume(2,30)", "playFavourite(1)");
        }
    }

    @Test
    void aRoomsQueuedSetVolumeIsSupersededJustBeforeItsOwnWrite() throws Exception {
        try (SonosRig rig = SonosRig.planning(1, 2, 3)) {
            rig.sonos.publish(Topologies.grouped(2, 1, 2, 3));
            CommandId first = rig.commands.setVolume("room_2", Bodies.value(10), SonosRig.CLIENT);
            CommandId last = rig.commands.setVolume("room_3", Bodies.value(10), SonosRig.CLIENT);
            rig.sonos.failNext(Step.SET_VOLUME, 3, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            rig.runEnqueued(1, favourite(null, 30));

            assertThat(rig.outcomeOf(first)).isInstanceOf(Outcome.Superseded.class);
            assertThat(rig.outcomeOf(last)).isInstanceOf(Outcome.Superseded.class);
        }
    }

    @Test
    void theRoomsWrittenBeforeAFailedVolumeHaveTheirSettlingClearedAndTheirVolumeReadAgain() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2, 3)) {
            rig.runQueued(2, new SetVolumeSpec(10, 60));
            assertThat(rig.store.get(rig.room(2)).desired().get("volume")).isEqualTo(new VolumeValue(10));
            rig.sonos.failNext(Step.SET_VOLUME, 3, new CallResult.TimedOut<>(Step.SET_VOLUME, true));

            Problem problem = problem(rig.runQueued(1, favourite(null, 30)));

            assertThat(problem.extensions()).containsEntry("failedStep", "volume/room_3");
            assertThat(rig.store.get(rig.room(2)).desired()).isNull();
            assertThat(rig.sonos.calls()).contains("refresh(1,RENDERING_CONTROL)", "refresh(2,RENDERING_CONTROL)")
                .doesNotContain("refresh(3,RENDERING_CONTROL)");
        }
    }

    @Test
    void aFailedJoinAfterTheVolumesAreWrittenStillClearsAndRefreshesThoseRooms() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.JOIN, 2, new CallResult.TimedOut<>(Step.JOIN, true));

            Problem problem = problem(rig.runQueued(1, favourite(List.of("room_2"), 30)));

            assertThat(problem.extensions()).containsEntry("failedStep", "group/room_2");
            assertThat(rig.sonos.calls()).contains("setVolume(1,30)", "setVolume(2,30)",
                "refresh(1,RENDERING_CONTROL)", "refresh(2,RENDERING_CONTROL)");
        }
    }

    @Test
    void aRegroupThatNeverSettlesRefreshesEachWrittenRoomOnce() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.regroupsApply(false);

            rig.runQueued(1, favourite(List.of("room_2"), 30));

            assertThat(rig.sonos.calls().stream().filter(call -> call.startsWith("refresh(")).toList())
                .containsExactlyInAnyOrder("refresh(1,RENDERING_CONTROL)", "refresh(2,RENDERING_CONTROL)");
        }
    }
}
