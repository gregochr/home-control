package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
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
    @ValueSource(strings = {"null", "[]", "5", "\"loud\"", "{}", "{\"volume\":null}", "{\"volume\":\"5\"}",
        "{\"volume\":5.5}", "{\"volume\":30.0}", "{\"volume\":1e1}", "{\"volume\":true}",
        "{\"volume\":[30]}", "{\"volume\":-1}", "{\"volume\":101}", "{\"volume\":3000000000}",
        "{\"volume\":4294967346}", "{\"value\":5}"})
    void anythingElseIsInvalid(String body) {
        assertThatThrownBy(() -> Validation.volume(Bodies.json(body))).isInstanceOf(CommandRejectedException.class)
            .satisfies(e -> assertThat(((CommandRejectedException) e).problem().type())
                .isEqualTo(ProblemType.INVALID_REQUEST));
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "[]", "5", "\"loud\"", "[{\"volume\":5}]"})
    void aBodyThatIsNotAnObjectIsRefusedWithTheObjectMessage(String body) {
        assertThatThrownBy(() -> Validation.volume(Bodies.json(body))).isInstanceOf(CommandRejectedException.class)
            .satisfies(e -> assertThat(((CommandRejectedException) e).problem().detail())
                .isEqualTo("The body must be a JSON object such as {\"volume\": 30}"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"value\":30}", "{\"volume\":null}", "{\"volume\":4294967346}"})
    void anObjectWithoutAUsableVolumeIsRefusedWithTheVolumeMessage(String body) {
        assertThatThrownBy(() -> Validation.volume(Bodies.json(body))).isInstanceOf(CommandRejectedException.class)
            .satisfies(e -> assertThat(((CommandRejectedException) e).problem().detail())
                .isEqualTo("volume must be an integer from 0 to 100"));
    }

    @Test
    void noBodyAtAllIsInvalid() {
        assertThatThrownBy(() -> Validation.volume(null)).isInstanceOf(CommandRejectedException.class);
    }

    private final ManualClock clock = new ManualClock();
    private final ResourceId resource = new ResourceId(ResourceKey.of("sonos"),
        SonosKinds.ROOMS, ResourceKey.of("room_1"));
    private final Catalogue.RoomEntry room = new Catalogue.RoomEntry(ResourceKey.of("room_1"), "id",
        FakeIds.player(1), "Room 1", null, 60, false, false);

    private Run runOf(SonosSpec spec, Duration runTime) {
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, clock.instant(),
            "test");
        return Run.of(command, ExecutionContext.of(null, null, resource, clock, clock.ticker(), runTime), room);
    }

    @Test
    void aRelativeCommandWaitsForLocksFiveSecondsAtMostAndASetUntilItsDeadline() {
        Duration deadline = Duration.ofSeconds(30);

        assertThat(runOf(new TransportSpec(Action.PLAY), deadline).lockDeadline().remaining())
            .isEqualTo(Duration.ofSeconds(5));
        assertThat(runOf(new SetVolumeSpec(10, 60), deadline).lockDeadline().remaining())
            .isEqualTo(Duration.ofSeconds(30));
        assertThat(runOf(new GroupVolumeSpec(10), deadline).lockDeadline().remaining())
            .isEqualTo(Duration.ofSeconds(30));
    }

    @Test
    void aRelativeCommandNeverWaitsPastItsOwnDeadline() {
        Duration deadline = Duration.ofSeconds(2);

        Run run = runOf(new TransportSpec(Action.PLAY), deadline);

        assertThat(run.lockDeadline().remaining()).isEqualTo(Duration.ofSeconds(2));
        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(2));
        assertThat(run.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void aCallGetsFiveSecondsWhenTheCommandHasMore() {
        Run run = runOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(30));

        assertThat(run.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(5));
        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(30));
    }
}
