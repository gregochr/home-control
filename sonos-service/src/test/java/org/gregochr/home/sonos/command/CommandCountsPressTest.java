package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.junit.jupiter.api.Test;

/** What a room was asked keeps counting until it has finished. */
class CommandCountsPressTest {

    private final AtomicLong nanos = new AtomicLong();
    private final CommandCounts counts = new CommandCounts(new FakeSonos(), nanos::get);

    @Test
    void anEarlierCommandStillRunningCountsAfterALaterOneHasFinished() {
        // Two queues: a later command on another room's queue may finish first.
        List<PlayerId> room = List.of(FakeIds.player(1));
        CommandId running = new CommandId(new UUID(0, 1));
        CommandId finished = new CommandId(new UUID(0, 2));
        counts.pressed(room, running);
        counts.pressed(room, finished);

        nanos.addAndGet(Duration.ofSeconds(10).toNanos());

        assertThat(counts.settled(room, running::equals)).isFalse();
        assertThat(counts.settled(room, id -> false)).isTrue();
    }
}
