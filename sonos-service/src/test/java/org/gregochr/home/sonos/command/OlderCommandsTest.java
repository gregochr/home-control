package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.testing.ManualClock;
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
        Instant now = clock.instant();

        assertThat(OlderCommands.limit(clock, now.plusSeconds(30))).isEqualTo(now.plusSeconds(10));
    }

    @Test
    void theWaitNeverGoesPastTheCommandsOwnDeadline() {
        ManualClock clock = new ManualClock();
        Instant now = clock.instant();

        assertThat(OlderCommands.limit(clock, now.plusSeconds(4))).isEqualTo(now.plusSeconds(4));
    }

    @Test
    void anOlderCommandThatIsNoLongerKnownIsTakenAsFinished() throws Exception {
        try (SonosRig rig = SonosRig.of(1); LogCapture log = new LogCapture()) {
            OlderCommands.await(rig.queues, List.of(unknownOlder(rig)), rig.clock.instant().plusSeconds(5),
                rig.clock);

            assertThat(log.messages()).noneMatch(message -> message.contains("still running"));
        }
    }

    @Test
    void withNoTimeLeftTheOlderCommandIsLoggedAsStillRunning() throws Exception {
        try (SonosRig rig = SonosRig.of(1); LogCapture log = new LogCapture()) {
            OlderCommands.await(rig.queues, List.of(unknownOlder(rig)), rig.clock.instant(), rig.clock);

            assertThat(log.messages()).anyMatch(message -> message.contains("was still running"));
        }
    }
}
