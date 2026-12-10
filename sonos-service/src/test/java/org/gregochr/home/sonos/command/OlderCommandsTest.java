package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.testing.TestLedgers;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** Waiting for the older commands a sweep found running: how long, and what a command that is gone means. */
class OlderCommandsTest {

    private static OlderCommands.Older unknownOlder(SonosRig rig) {
        return new OlderCommands.Older(rig.room(1), new CommandId(UUID.randomUUID()));
    }

    @Test
    void theWaitIsTheRunningWaitWhenTheDeadlineIsFurtherOff() {
        ManualClock clock = new ManualClock();
        Deadline lockDeadline = Deadline.after(clock.ticker(), Duration.ofSeconds(30));

        assertThat(OlderCommands.limit(lockDeadline).remaining()).isEqualTo(Duration.ofSeconds(10));
    }

    @Test
    void theWaitNeverGoesPastTheCommandsOwnDeadline() {
        ManualClock clock = new ManualClock();
        Deadline lockDeadline = Deadline.after(clock.ticker(), Duration.ofSeconds(4));

        assertThat(OlderCommands.limit(lockDeadline).remaining()).isEqualTo(Duration.ofSeconds(4));
    }

    @Test
    void anOlderCommandThatIsNoLongerKnownIsTakenAsFinished() throws Exception {
        try (SonosRig rig = SonosRig.of(1); LogCapture log = new LogCapture()) {
            OlderCommands.await(TestLedgers.over(rig.queues), List.of(unknownOlder(rig)),
                rig.time.after(Duration.ofSeconds(5)));

            assertThat(log.messages()).noneMatch(message -> message.contains("still running"));
        }
    }

    @Test
    void withNoTimeLeftTheOlderCommandIsLoggedAsStillRunning() throws Exception {
        try (SonosRig rig = SonosRig.of(1); LogCapture log = new LogCapture()) {
            OlderCommands.await(TestLedgers.over(rig.queues), List.of(unknownOlder(rig)),
                rig.time.after(Duration.ZERO));

            assertThat(log.messages()).anyMatch(message -> message.contains("was still running"));
        }
    }
}
