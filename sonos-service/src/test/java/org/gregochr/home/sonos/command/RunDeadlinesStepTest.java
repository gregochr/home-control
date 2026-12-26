package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The lock, command and call deadlines of a run are on the monotonic ticker of the command's context, so a step of the
 * wall clock moves none of them. The clock has a manual ticker coupled to it: {@code advance} moves both and
 * {@code jumpTo} only the wall clock. Each boundary is read one nanosecond before it and exactly at it.
 */
class RunDeadlinesStepTest {

    private static final Duration HOUR = Duration.ofHours(1);
    private static final Duration CALL_LIMIT = Duration.ofSeconds(5);

    private final ManualClock clock = new ManualClock();
    private final ManualTicker ticker = new ManualTicker();
    private final ResourceId resource = new ResourceId(ResourceKey.of("sonos"), SonosKinds.ROOMS,
        ResourceKey.of("room_1"));
    private final Catalogue.RoomEntry room = new Catalogue.RoomEntry(ResourceKey.of("room_1"), "id",
        FakeIds.player(1), "Room 1", null, 60, false, false);

    @BeforeEach
    void coupleTheTicker() {
        clock.coupleTicker(ticker);
    }

    private Run runOf(SonosSpec spec, Duration commandTime) {
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, clock.instant(),
            "test");
        ExecutionContext context = ExecutionContext.of(null, null, resource, clock,
            clock.ticker(), commandTime);
        return Run.of(command, context, room);
    }

    private void stepWallClock(Duration by) {
        clock.jumpTo(clock.instant().plus(by));
    }

    private static void assertPassesAt(Deadline deadline, ManualClock clock, Duration length) {
        clock.advance(length.minusNanos(1));
        assertThat(deadline.hasPassed()).as("one nanosecond before").isFalse();
        assertThat(deadline.remainingNanos()).isEqualTo(1L);
        clock.advance(Duration.ofNanos(1));
        assertThat(deadline.hasPassed()).as("exactly at the deadline").isTrue();
        assertThat(deadline.remainingNanos()).isZero();
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void theRelativeLockDeadlineIsFiveSecondsOnTheTickerWhateverTheWallClockDoes(long seconds) {
        Run run = runOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(30));
        stepWallClock(Duration.ofSeconds(seconds));

        assertThat(run.lockDeadline().remaining()).isEqualTo(Run.RELATIVE_LOCK_WAIT);
        assertPassesAt(run.lockDeadline(), clock, Run.RELATIVE_LOCK_WAIT);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aSteppedClockBeforeTheRunIsMadeChangesNothingEither(long seconds) {
        stepWallClock(Duration.ofSeconds(seconds));

        Run run = runOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(30));

        assertThat(run.lockDeadline().remaining()).isEqualTo(Run.RELATIVE_LOCK_WAIT);
        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(30));
        assertThat(run.callDeadline().remaining()).isEqualTo(CALL_LIMIT);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aNonRelativeCommandWaitsForLocksUntilTheCommandDeadlineOnTheTicker(long seconds) {
        Run run = runOf(new SetVolumeSpec(10, 60), Duration.ofSeconds(30));
        stepWallClock(Duration.ofSeconds(seconds));

        assertThat(run.lockDeadline().remaining()).isEqualTo(Duration.ofSeconds(30));
        assertPassesAt(run.lockDeadline(), clock, Duration.ofSeconds(30));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void theCommandDeadlineIsTheContextsRunDeadline(long seconds) {
        Run run = runOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(30));
        stepWallClock(Duration.ofSeconds(seconds));

        assertThat(run.commandDeadline().tick()).isEqualTo(run.context().runDeadline().tick());
        assertPassesAt(run.commandDeadline(), clock, Duration.ofSeconds(30));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aCallGetsFiveSecondsFromWhenItIsAskedForAndNotMoreThanTheCommandHasLeft(long seconds) {
        Run run = runOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(8));
        stepWallClock(Duration.ofSeconds(seconds));
        assertThat(run.callDeadline().remaining()).isEqualTo(CALL_LIMIT);

        clock.advance(Duration.ofSeconds(4));
        stepWallClock(Duration.ofSeconds(seconds));
        Deadline last = run.callDeadline();

        assertThat(last.remaining()).as("the command has only four seconds left").isEqualTo(Duration.ofSeconds(4));
        assertThat(last.tick()).isEqualTo(run.commandDeadline().tick());
        assertPassesAt(last, clock, Duration.ofSeconds(4));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aCallDeadlineIsMadeAtTheMomentOfTheAskSoALaterCallGetsItsOwnFiveSeconds(long seconds) {
        Run run = runOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(60));
        Deadline first = run.callDeadline();
        clock.advance(Duration.ofSeconds(3));
        stepWallClock(Duration.ofSeconds(seconds));
        Deadline second = run.callDeadline();

        assertThat(second.tick() - first.tick()).isEqualTo(Duration.ofSeconds(3).toNanos());
        assertThat(second.remaining()).isEqualTo(CALL_LIMIT);
        assertThat(first.remaining()).isEqualTo(Duration.ofSeconds(2));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aCallAndACommandThatEndTogetherTieOnTheCommandsOwnDeadline(long seconds) {
        Run run = runOf(new TransportSpec(Action.PLAY), CALL_LIMIT);
        stepWallClock(Duration.ofSeconds(seconds));

        assertThat(run.callDeadline().tick()).isEqualTo(run.commandDeadline().tick());
        assertThat(run.lockDeadline().tick()).as("a lock wait of exactly the time left is the command's deadline")
            .isEqualTo(run.commandDeadline().tick());
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aRelativeLockWaitOneNanosecondShorterThanTheCommandBindsFirst(long seconds) {
        Run shorter = Run.of(new QueuedCommand(new TransportSpec(Action.PLAY), new CommandId(UUID.randomUUID()),
            resource, clock.instant(), "test"), ExecutionContext.of(null, null, resource, clock,
            clock.ticker(), Duration.ofSeconds(5).plusNanos(1)), room);
        stepWallClock(Duration.ofSeconds(seconds));

        assertThat(shorter.lockDeadline().remaining()).isEqualTo(Duration.ofSeconds(5));
        assertThat(shorter.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(5).plusNanos(1));
        assertThat(shorter.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(5));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void theRelativeWaitIsTheOneGivenToTheRun(long seconds) {
        QueuedCommand command = new QueuedCommand(new TransportSpec(Action.PLAY), new CommandId(UUID.randomUUID()),
            resource, clock.instant(), "test");
        ExecutionContext context = ExecutionContext.of(null, null, resource, clock,
            clock.ticker(), Duration.ofSeconds(30));
        stepWallClock(Duration.ofSeconds(seconds));

        Run run = Run.of(command, context, room, Duration.ofMillis(750));

        assertThat(run.lockDeadline().remaining()).isEqualTo(Duration.ofMillis(750));
    }

    private Run acceptedRunOf(SonosSpec spec, Duration waited, Duration commandTime) {
        QueuedCommand command = new QueuedCommand(spec, new CommandId(UUID.randomUUID()), resource, clock.instant(),
            "test", 1L, clock.ticker().getAsLong());
        clock.advance(waited);
        ExecutionContext context = ExecutionContext.of(null, null, resource, clock, clock.ticker(), commandTime);
        return Run.of(command, context, room);
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 4, 29})
    void aPauseWaitsForLocksForWhatIsLeftOfThirtySecondsSinceItWasAccepted(long waited) {
        Run run = acceptedRunOf(new TransportSpec(Action.PAUSE), Duration.ofSeconds(waited), Duration.ofSeconds(30));

        assertThat(run.lockDeadline().remaining()).isEqualTo(Duration.ofSeconds(30 - waited));
        assertThat(run.waited()).isEqualTo(Duration.ofSeconds(waited));
        assertPassesAt(run.lockDeadline(), clock, Duration.ofSeconds(30 - waited));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 4})
    void everyOtherRelativeCommandStillHasFiveSecondsFromItsStart(long waited) {
        Run run = acceptedRunOf(new TransportSpec(Action.PLAY), Duration.ofSeconds(waited), Duration.ofSeconds(30));

        assertThat(run.lockDeadline().remaining()).isEqualTo(Duration.ofSeconds(5));
    }

    /** Run at once, then 0 or 29 s pass before the call: the send has its whole limit either way. */
    @ParameterizedTest
    @ValueSource(longs = {0, 29, 31})
    void aPausesDeviceCallHasTheWholeLimitWhateverIsLeftOfTheCommand(long later) {
        Run run = acceptedRunOf(new TransportSpec(Action.PAUSE), Duration.ZERO, Duration.ofSeconds(30));

        clock.advance(Duration.ofSeconds(later));

        assertThat(run.callDeadline().remaining()).isEqualTo(CALL_LIMIT);
    }

    @ParameterizedTest
    @CsvSource({"0, 30", "25, 5", "29, 5", "31, 5"})
    void aPausesLaterLockWaitHasAtLeastTheCallLimit(long later, long remaining) {
        Run run = acceptedRunOf(new TransportSpec(Action.PAUSE), Duration.ZERO, Duration.ofSeconds(30));

        clock.advance(Duration.ofSeconds(later));

        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(remaining));
    }

    @Test
    void anyOtherCommandsCallStillEndsWithTheCommand() {
        Run run = acceptedRunOf(new TransportSpec(Action.PLAY), Duration.ZERO, Duration.ofSeconds(30));

        clock.advance(Duration.ofSeconds(29));

        assertThat(run.callDeadline().remaining()).isEqualTo(Duration.ofSeconds(1));
        assertThat(run.commandDeadline().remaining()).isEqualTo(Duration.ofSeconds(1));
    }

    @ParameterizedTest
    @ValueSource(longs = {8})
    void aPausesWaitNeverOutlastsTheCommandsOwnDeadline(long commandSeconds) {
        Run run = acceptedRunOf(new TransportSpec(Action.PAUSE), Duration.ZERO, Duration.ofSeconds(commandSeconds));

        assertThat(run.lockDeadline().tick()).isEqualTo(run.context().runDeadline().tick());
    }
}
