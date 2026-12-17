package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.noop;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.util.stream.Stream;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/** The transport commands: which speaker they call, and the one retry after a refusal. */
class ExecutorTransportTest {

    @ParameterizedTest
    @EnumSource(value = Action.class, names = {"PLAY", "PAUSE", "NEXT", "PREVIOUS"})
    void aSingleCallGoesToTheCoordinatorOfTheGroup(Action action) throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            Outcome outcome = rig.run(2, new TransportSpec(action));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly(action.label() + "(1)");
        }
    }

    static Stream<Arguments> playPauseCases() {
        return Stream.of(
            Arguments.of(TransportState.PLAYING, "pause(1)"),
            Arguments.of(TransportState.TRANSITIONING, "pause(1)"),
            Arguments.of(TransportState.PAUSED, "play(1)"),
            Arguments.of(TransportState.STOPPED, "play(1)"),
            Arguments.of(TransportState.NO_MEDIA, "play(1)"));
    }

    @ParameterizedTest
    @MethodSource("playPauseCases")
    void playPauseReadsTheStateThenDoesTheOpposite(TransportState state, String call) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.transportOf(1, state);

            rig.run(1, new TransportSpec(Action.PLAYPAUSE));

            assertThat(rig.sonos.calls()).containsExactly("transportInfo(1)", call);
        }
    }

    @Test
    void aFailedReadStopsPlayPauseAndNamesItsStep() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.TRANSPORT_INFO, 1, new CallResult.TimedOut<>(Step.TRANSPORT_INFO, true));

            var problem = problem(rig.run(1, new TransportSpec(Action.PLAYPAUSE)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
            assertThat(problem.extensions()).containsEntry("failedStep", "transport-info");
            assertThat(rig.sonos.calls()).containsExactly("transportInfo(1)");
        }
    }

    @Test
    void aRefusalReadsTheTopologyAgainAndRetriesOnANewCoordinator() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.PLAY));
            Topology moved = Topologies.grouped(2, 2, 1);
            // The read that finds the new coordinator, and the one made with its lock held.
            rig.sonos.readsAnswer(new CallResult.Ok<>(moved));
            rig.sonos.readsAnswer(new CallResult.Ok<>(moved));

            Outcome outcome = rig.run(2, new TransportSpec(Action.PLAY));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("play(1)", "readTopology(2)", "readTopology(2)", "play(2)");
        }
    }

    @Test
    void aPlayOrPauseRefusedOnAStaleCoordinatorChecksEveryTimeAgainstTheDirectReadAndNeverTheStaleCache()
        throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.transportOf(1, TransportState.PAUSED);
            rig.sonos.transportOf(2, TransportState.PAUSED);
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.PLAY));
            Topology moved = Topologies.grouped(2, 2, 1);
            // The read that finds the new coordinator, the one made with its lock held, and the one made after the
            // state read; the link's cache (not updated by these reads in the fake) still says player 1 coordinates.
            rig.sonos.readsAnswer(new CallResult.Ok<>(moved));
            rig.sonos.readsAnswer(new CallResult.Ok<>(moved));
            rig.sonos.readsAnswer(new CallResult.Ok<>(moved));

            Outcome outcome = rig.run(2, new TransportSpec(Action.PLAYPAUSE));

            assertThat(outcome).isEqualTo(new Outcome.Succeeded(false, null));
            assertThat(rig.sonos.calls()).containsExactly("transportInfo(1)", "play(1)", "readTopology(2)",
                "readTopology(2)", "transportInfo(2)", "readTopology(2)", "play(2)");
        }
    }

    @Test
    void aRefusalWithTheSameCoordinatorFailsAsNotAvailable() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.NEXT, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.NEXT));

            var problem = problem(rig.run(1, new TransportSpec(Action.NEXT)));

            assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
            assertThat(problem.extensions()).containsEntry("reason", "not-available")
                .containsEntry("failedStep", "next");
            assertThat(rig.sonos.calls()).containsExactly("next(1)", "readTopology(1)");
        }
    }

    @Test
    void aRefusalWhenTheTopologyCannotBeReadFailsAsRefused() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failNext(Step.PAUSE, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PAUSE));
            rig.sonos.readsAnswer(new CallResult.TimedOut<>(Step.READ_TOPOLOGY, true));

            var problem = problem(rig.run(1, new TransportSpec(Action.PAUSE)));

            assertThat(problem.extensions()).containsEntry("reason", "not-available");
        }
    }

    @Test
    void aRefusalWhenTheRoomHasLeftTheTopologyFailsAsRefused() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.failNext(Step.PAUSE, 1, new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PAUSE));
            rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.of(2, 2)));

            var problem = problem(rig.run(1, new TransportSpec(Action.PAUSE)));

            assertThat(problem.extensions()).containsEntry("reason", "not-available");
        }
    }

    @Test
    void theRetryHappensOnceEvenIfTheNewCoordinatorRefuses() throws Exception {
        try (SonosRig rig = SonosRig.grouped(1, 2)) {
            rig.sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800,
                Step.PLAY));
            rig.sonos.failNext(Step.PLAY, 2, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY));
            rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.grouped(2, 2, 1)));
            rig.sonos.readsAnswer(new CallResult.Ok<>(Topologies.grouped(2, 2, 1)));

            var problem = problem(rig.run(2, new TransportSpec(Action.PLAY)));

            assertThat(problem.extensions()).containsEntry("reason", "unplayable");
            assertThat(rig.sonos.calls()).containsExactly("play(1)", "readTopology(2)", "readTopology(2)", "play(2)");
        }
    }

    @Test
    void aRoomThatHasLeftTheTopologyBeforeTheCommandRunsIsGone() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.setTopology(Topologies.of(2, 2));

            var problem = problem(rig.run(1, new TransportSpec(Action.PLAY)));

            assertThat(problem.type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void playPauseOnAnIdleSpeakerIsNeverAnoop() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            Outcome outcome = rig.run(1, new TransportSpec(Action.PLAYPAUSE));

            assertThat(noop(outcome)).isFalse();
        }
    }
}
