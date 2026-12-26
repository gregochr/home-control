package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.junit.jupiter.api.Test;

/** The newest accepted wish for music of each room, by acceptance sequence and not by when it was written down. */
class CommandCountsWishTest {

    private final CommandCounts counts = new CommandCounts(new FakeSonos());

    private static QueuedCommand play(long sequence) {
        return new QueuedCommand(new TransportSpec(Action.PLAY), new CommandId(UUID.randomUUID()),
            new ResourceId(ResourceKey.of("sonos"), SonosKinds.ROOMS, ResourceKey.of("room_1")), Instant.EPOCH,
            "test", sequence, 0L);
    }

    @Test
    void theNewestWishOfTheRoomsAskedIsNamedEvenIfAnOlderOneIsWrittenLater() {
        QueuedCommand older = play(3);
        QueuedCommand newer = play(5);
        QueuedCommand elsewhere = play(9);

        counts.wished(newer, List.of(FakeIds.player(1)));
        counts.wished(older, List.of(FakeIds.player(1), FakeIds.player(2)));
        counts.wished(elsewhere, List.of(FakeIds.player(3)));

        assertThat(counts.wishAfter(List.of(FakeIds.player(2), FakeIds.player(1)), 2)).contains(newer.id());
        assertThat(counts.wishAfter(List.of(FakeIds.player(2)), 2)).contains(older.id());
    }

    @Test
    void aNewerWishWrittenAfterAnOlderOneReplacesIt() {
        QueuedCommand older = play(3);
        QueuedCommand newer = play(5);

        counts.wished(older, List.of(FakeIds.player(1)));
        counts.wished(newer, List.of(FakeIds.player(1)));

        assertThat(counts.wishAfter(List.of(FakeIds.player(1)), 2)).contains(newer.id());
    }

    @Test
    void onlyAWishAcceptedAfterTheCommandAskingCounts() {
        QueuedCommand wish = play(5);
        counts.wished(wish, List.of(FakeIds.player(1)));

        assertThat(counts.wishAfter(List.of(FakeIds.player(1)), 4)).contains(wish.id());
        assertThat(counts.wishAfter(List.of(FakeIds.player(1)), 5)).isEmpty();
        assertThat(counts.wishAfter(List.of(FakeIds.player(2)), 0)).isEmpty();
    }
}
