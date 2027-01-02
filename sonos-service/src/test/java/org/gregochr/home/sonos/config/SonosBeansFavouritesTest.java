package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.command.CommandCounts;
import org.gregochr.home.sonos.command.FavouriteSpec;
import org.gregochr.home.sonos.command.RampIntake;
import org.gregochr.home.sonos.command.RelayPlays;
import org.gregochr.home.sonos.command.SonosCommands;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RelayDirectory;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.testing.Readings;
import org.gregochr.home.sonos.testing.ExecutorRuns;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;
import org.junit.jupiter.api.Test;

/** The beans hand the favourites cache's rate-limited re-read to both places that ask for one. */
class SonosBeansFavouritesTest {

    private final SonosBeans beans = new SonosBeans();
    private final ManualClock clock = new ManualClock();
    private final List<Runnable> tasks = new ArrayList<>();
    private final AtomicInteger reads = new AtomicInteger();
    private final FavouritesCache cache = new FavouritesCache(tasks::add, deadline -> {
        reads.incrementAndGet();
        return new CallResult.Ok<>(List.of());
    }, clock.ticker(), Duration.ofSeconds(15), Readings.into(list -> { }));

    private void settle() {
        while (!tasks.isEmpty()) {
            tasks.remove(0).run();
        }
    }

    @Test
    void twoUnknownAliasesInARowMakeOneRead() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            SonosCommands commands = beans.sonosCommands(new RoomLookup(rig.states), rig.sonos, rig.queues,
                rig.settings, cache,
                new RampIntake(new RampWindow(rig.clock, Duration.ofHours(1), Duration.ofHours(4))),
                new CommandCounts(rig.sonos));
            String room = rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow().key().value();

            assertThatThrownBy(() -> commands.favourite(room, "nope", null, SonosRig.CLIENT))
                .isInstanceOf(CommandRejectedException.class);
            assertThatThrownBy(() -> commands.favourite(room, "nope", null, SonosRig.CLIENT))
                .isInstanceOf(CommandRejectedException.class);
            settle();

            assertThat(reads).hasValue(1);
        }
    }

    @Test
    void twoFavouritesFoundGoneInARowMakeOneRead() throws Exception {
        try (SonosRig rig = SonosRig.of(1)) {
            rig.sonos.favouritePlayIs(new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.GONE, null)));
            var executor = beans.commandExecutor(rig.sonos, rig.states, rig.locks, cache,
                SonosRampSettings.DEFAULT, new RelayPlays(
                    new RelayDirectory(clock.ticker(), address -> null, Optional::empty, 1),
                    rig.counts, clock.ticker()), rig.counts);
            FavouriteSpec spec = new FavouriteSpec("fav_a", "FV:2/1", null, null);

            ExecutorRuns.run(rig, executor, 1, spec);
            ExecutorRuns.run(rig, executor, 1, spec);
            settle();

            assertThat(reads).hasValue(1);
        }
    }
}
