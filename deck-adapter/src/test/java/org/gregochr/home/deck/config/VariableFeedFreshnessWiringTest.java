package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableFeed;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.platform.client.follow.FreshnessKit;
import org.gregochr.home.platform.client.follow.StreamEnvironment;
import org.gregochr.home.platform.client.follow.StreamSettings;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The feed reads the real streams' freshness through the same factory {@code CompanionBeans} uses, on one coupled
 * ticker: a step of the wall clock an hour either way changes neither the link nor the sync time that is pushed, nor
 * the tick that writes them.
 */
class VariableFeedFreshnessWiringTest {

    private final ManualScheduler scheduler = new ManualScheduler();
    private final ManualClock clock = scheduler.clock();
    private final List<Map<String, String>> offers = new ArrayList<>();

    private List<String> offered(String name) {
        return offers.stream().filter(offer -> offer.containsKey(name)).map(offer -> offer.get(name)).toList();
    }

    @ParameterizedTest
    @ValueSource(longs = {3_600, -3_600})
    void aStepOfTheWallClockChangesNeitherTheLinkNorTheSyncTimeNorTheTickThatWritesThem(long step) {
        clock.coupleTicker(new ManualTicker());
        DeckLayout layout = Layouts.sample();
        DeckStreams streams = new DeckStreams(layout, StreamSettings.defaults(),
            new StreamEnvironment(clock.ticker(), scheduler, new ParkingWaiter(clock), new FixedRandom(0.5),
                new LivenessRegistry()));
        FreshnessKit.connectedAndCaughtUp(streams.freshness(ServiceName.HUE));
        VariableFeed feed = new VariableFeed(layout, streams::mirror, CompanionBeans.linkSource(streams),
            offers::add, new VariableFeed.Environment(clock, clock.ticker(), scheduler));
        feed.start();
        scheduler.advance(Duration.ofSeconds(5));
        List<String> syncTimes = offered("hue_sync_ts");

        clock.jumpTo(clock.instant().plusSeconds(step));
        scheduler.advance(Duration.ofSeconds(4));

        assertThat(offered("hue_link")).as("one link tick a second: the start and nine ticks")
            .hasSize(10).containsOnly("ok");
        assertThat(offered("hue_sync_ts")).as("the stream stayed fresh, so no new sync time").isEqualTo(syncTimes)
            .hasSize(1);
        assertThat(offered("sonos_link")).containsOnly("offline");
        feed.stop();
    }
}
