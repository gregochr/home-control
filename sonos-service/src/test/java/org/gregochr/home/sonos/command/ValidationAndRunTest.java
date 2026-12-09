package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.Bodies;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The body check on volumes, and the deadlines a run works to. */
class ValidationAndRunTest {

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 50, 100})
    void aVolumeFromZeroToOneHundredIsAccepted(int volume) {
        assertThat(Validation.volume(Bodies.value(volume))).isEqualTo(volume);
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "5", "\"loud\"", "{}", "{\"value\":null}", "{\"value\":\"5\"}",
        "{\"value\":5.5}", "{\"value\":-1}", "{\"value\":101}", "{\"value\":3000000000}", "{\"volume\":5}"})
    void anythingElseIsInvalid(String body) {
        assertThatThrownBy(() -> Validation.volume(Bodies.json(body))).isInstanceOf(CommandRejectedException.class)
            .satisfies(e -> assertThat(((CommandRejectedException) e).problem().type())
                .isEqualTo(ProblemType.INVALID_REQUEST));
    }

    @Test
    void noBodyAtAllIsInvalid() {
        assertThatThrownBy(() -> Validation.volume(null)).isInstanceOf(CommandRejectedException.class);
    }

    private final ManualClock clock = new ManualClock();
    private final ResourceId resource = new ResourceId(ResourceKey.of("sonos"),
        SonosKinds.ROOMS, ResourceKey.of("room_1"));
    private final Catalogue.RoomEntry room = new Catalogue.RoomEntry(ResourceKey.of("room_1"), "id",
        FakeIds.player(1), "Room 1", null, 60, false);

    private Run runOf(SonosSpec spec, Instant deadline) {
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, clock.instant(),
            "test");
        return Run.of(command, new ExecutionContext(null, null, resource, clock, deadline), room);
    }

    @Test
    void aRelativeCommandWaitsForLocksFiveSecondsAtMostAndASetUntilItsDeadline() {
        Instant deadline = clock.instant().plusSeconds(30);

        assertThat(runOf(new TransportSpec(Action.PLAY), deadline).lockDeadline().remaining())
            .isEqualTo(Duration.ofSeconds(5));
        assertThat(runOf(new SetVolumeSpec(10, 60), deadline).lockDeadline().remaining())
            .isEqualTo(Duration.ofSeconds(30));
        assertThat(runOf(new GroupVolumeSpec(10), deadline).lockDeadline().remaining())
            .isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aRelativeCommandNeverWaitsPastItsOwnDeadline() {
        Instant deadline = clock.instant().plusSeconds(2);

        Run run = runOf(new TransportSpec(Action.PLAY), deadline);

        assertThat(run.lockDeadline().remaining()).isEqualTo(Duration.ofSeconds(2));
        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(2));
        assertThat(run.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void aCallGetsFiveSecondsWhenTheCommandHasMore() {
        Run run = runOf(new TransportSpec(Action.PLAY), clock.instant().plusSeconds(30));

        assertThat(run.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(5));
        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(30));
    }
}
