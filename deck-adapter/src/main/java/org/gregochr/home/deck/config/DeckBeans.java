package org.gregochr.home.deck.config;

import java.time.Clock;
import java.time.Duration;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.UnresolvedKeys;
import org.gregochr.home.deck.events.StreamEnvironment;
import org.gregochr.home.deck.events.StreamSettings;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The adapter's beans: the checked layout, the two streams and what starts and reports on them. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(DeckProperties.class)
class DeckBeans {

    private static final Duration UNRESOLVED_GRACE = Duration.ofSeconds(60);

    @Bean
    DeckLayout deckLayout(DeckProperties properties) {
        return properties.layout();
    }

    @Bean
    StreamSettings streamSettings() {
        return StreamSettings.defaults();
    }

    @Bean
    StreamEnvironment streamEnvironment(Clock clock,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, Scheduler scheduler,
            LivenessRegistry liveness) {
        return new StreamEnvironment(clock, ticker, scheduler, new ClockWaiter(), RandomGenerator.getDefault(),
            liveness);
    }

    @Bean
    DeckStreams deckStreams(DeckLayout layout, StreamSettings settings, StreamEnvironment environment) {
        return new DeckStreams(layout, settings, environment);
    }

    @Bean
    UnresolvedKeys unresolvedKeys(DeckStreams streams, DeckLayout layout,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        UnresolvedKeys keys = new UnresolvedKeys(streams::mirror, layout::resourcePaths, ticker, UNRESOLVED_GRACE);
        streams.addListener(keys::observe);
        return keys;
    }

    @Bean
    DeckStatus deckStatus(DeckStreams streams, UnresolvedKeys unresolved) {
        return new DeckStatus(streams, unresolved);
    }

    @Bean
    StreamLifecycle streamLifecycle(DeckStreams streams, UnresolvedKeys unresolved, Scheduler scheduler) {
        return new StreamLifecycle(streams, unresolved, scheduler);
    }
}
