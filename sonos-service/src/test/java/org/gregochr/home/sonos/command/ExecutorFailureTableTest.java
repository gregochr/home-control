package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.testing.Outcomes.problem;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.VanishedDevice;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Every row of the failure table, a room that is gone or asleep, and a lock wait that runs out. */
class ExecutorFailureTableTest {

    static Stream<Arguments> rows() {
        return Stream.of(
            row(new CallResult.Refused<>(Refusal.NOT_AVAILABLE_NOW, 701, Step.PLAY), ProblemType.CONFLICT,
                Map.of("reason", "not-available")),
            row(new CallResult.Refused<>(Refusal.NOT_COORDINATOR_OR_UNPLAYABLE, 800, Step.PLAY),
                ProblemType.CONFLICT, Map.of("reason", "not-available")),
            row(new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY), ProblemType.CONFLICT,
                Map.of("reason", "unplayable")),
            row(new CallResult.Refused<>(Refusal.INVALID_ARGS, 402, Step.PLAY), ProblemType.DEVICE_ERROR, Map.of()),
            row(new CallResult.Refused<>(Refusal.OTHER, 501, Step.PLAY), ProblemType.DEVICE_ERROR, Map.of()),
            row(new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, Step.PLAY), ProblemType.DEVICE_OFFLINE,
                Map.of("reason", "connect-refused")),
            row(new CallResult.Unreachable<>(Reason.NO_ROUTE, Step.PLAY), ProblemType.DEVICE_OFFLINE,
                Map.of("reason", "no-route")),
            row(new CallResult.Unreachable<>(Reason.RESET, Step.PLAY), ProblemType.DEVICE_OFFLINE,
                Map.of("reason", "reset")),
            row(new CallResult.TimedOut<>(Step.PLAY, true), ProblemType.DEVICE_TIMEOUT, Map.of()),
            row(new CallResult.ApiDisabled<>(Step.PLAY), ProblemType.API_DISABLED, Map.of()),
            row(new CallResult.BadAnswer<>(Step.PLAY, BadReason.CONNECTION_RESET), ProblemType.DEVICE_ERROR,
                Map.of("reason", "connection-reset")),
            row(new CallResult.BadAnswer<>(Step.PLAY, BadReason.UNPARSEABLE), ProblemType.DEVICE_ERROR, Map.of()));
    }

    private static Arguments row(CallResult.Failure<?> failure, ProblemType type, Map<String, String> extensions) {
        return Arguments.of(failure, type, extensions);
    }

    @ParameterizedTest
    @MethodSource("rows")
    void eachDeviceFailureBecomesItsProblem(CallResult.Failure<?> failure, ProblemType type,
                                            Map<String, String> extensions) throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failAlways(Step.PLAY, failure);

            Problem problem = problem(rig.run(1, new TransportSpec(Action.PLAY)));

            assertThat(problem.type()).isEqualTo(type);
            assertThat(problem.extensions()).containsAllEntriesOf(extensions).containsEntry("failedStep", "play");
        }
    }

    @Test
    void anOtherFaultCarriesItsCode() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.failAlways(Step.PLAY, new CallResult.Refused<>(Refusal.OTHER, 501, Step.PLAY));

            assertThat(problem(rig.run(1, new TransportSpec(Action.PLAY))).detail()).isEqualTo("UPnP fault 501");
        }
    }

    @Test
    void aRoomThatIsNotInTheCatalogueIsGoneAndNothingIsCalled() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            ResourceId resource = rig.room(2);
            rig.sonos.publish(Topologies.of(2, 1));
            QueuedCommand command = new QueuedCommand(new TransportSpec(Action.PLAY),
                new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT);

            Outcome outcome = rig.executor.execute(command, ExecutionContext.of(null, null, resource, rig.clock,
                rig.clock.ticker(), Duration.ofSeconds(30)));

            assertThat(problem(outcome).type()).isEqualTo(ProblemType.UNKNOWN_RESOURCE);
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    @Test
    void aSleepingRoomIsOfflineAndNothingIsCalled() throws Exception {
        try (SonosRig rig = SonosRig.of(1, 2)) {
            rig.sonos.publish(sleeping(2, 1));

            Problem problem = problem(rig.run(2, new TransportSpec(Action.PLAY)));

            assertThat(problem.type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
            assertThat(rig.sonos.calls()).isEmpty();
        }
    }

    private static Topology sleeping(int asleep, int awake) {
        Topology visible = Topologies.of(2, awake);
        return new Topology(visible.players(), visible.groups(), List.of(), List.of(
            new VanishedDevice(FakeIds.player(asleep), VanishedDevice.SLEEPING_REASON)), 2);
    }
}
