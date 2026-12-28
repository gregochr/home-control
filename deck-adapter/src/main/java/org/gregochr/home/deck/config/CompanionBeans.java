package org.gregochr.home.deck.config;

import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.deck.companion.CompanionApi;
import org.gregochr.home.deck.companion.OrderedSet;
import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.deck.companion.PusherSettings;
import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.LinkSource;
import org.gregochr.home.deck.deck.VariableFeed;
import org.gregochr.home.deck.deck.VariableNames;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.web.client.RestClient;

/** The beans of the variables and the Companion push (STEP-5 5b): the HTTP call, pusher, feed and their start. */
@Configuration(proxyBeanMethods = false)
class CompanionBeans {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);
    private static final Duration PUSH_DEADLINE = Duration.ofSeconds(2);

    @Bean
    DeadlineRequestFactory companionRequestFactory(
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new DeadlineRequestFactory(ticker, CONNECT_TIMEOUT, PUSH_DEADLINE);
    }

    @Bean
    CompanionApi companionApi(DeadlineRequestFactory factory, DeckLayout layout) {
        return new RestCompanionApi(RestClient.builder().requestFactory(factory)
            .baseUrl(layout.companionUrl().toString()).build());
    }

    @Bean
    Pusher companionPusher(DeckLayout layout, CompanionApi api,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, Scheduler scheduler,
            LivenessRegistry liveness) {
        return new Pusher(new HashSet<>(VariableNames.all(layout)), musicSets(layout), api,
            PusherSettings.defaults(layout.resyncPeriod()),
            new Pusher.Environment(ticker, new ClockWaiter(), RandomGenerator.getDefault(), scheduler, liveness));
    }

    /** Each music entry's label and item describe what its play body plays: they are never allowed to disagree. */
    static List<OrderedSet> musicSets(DeckLayout layout) {
        return layout.musicEntries().stream().map(key -> new OrderedSet(
            List.of(VariableNames.musicName(key), VariableNames.musicItem(key)), VariableNames.musicPlay(key)))
            .toList();
    }

    @Bean
    VariableFeed variableFeed(DeckLayout layout, DeckStreams streams, Pusher pusher, Clock clock,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, Scheduler scheduler) {
        VariableFeed feed = new VariableFeed(layout, streams::mirror,
            linkSource(streams), pusher::offer,
            new VariableFeed.Environment(clock, ticker, scheduler));
        streams.addListener(feed::mirrorChanged);
        return feed;
    }

    /** Where the feed reads each stream's link: the streams' own freshness, judged on the monotonic ticker. */
    static LinkSource linkSource(DeckStreams streams) {
        return service -> streams.freshness(service).link();
    }

    @Bean
    VariableLifecycle variableLifecycle(Pusher pusher, VariableFeed feed) {
        return new VariableLifecycle(pusher, feed);
    }

    /** The one {@code DeviceStatusProvider} the health component reads: the streams' report plus Companion's. */
    @Bean
    @Primary
    DeviceStatusProvider deviceStatus(DeckStatus streams, Pusher pusher) {
        return new CompanionStatus(streams, pusher);
    }
}
