package org.gregochr.home.music.config;

import java.time.Clock;
import java.util.function.LongSupplier;

import org.gregochr.home.music.apple.AppleSeams;
import org.gregochr.home.music.apple.StubApple;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Puts the service on a clock and scheduler the test moves, so no read happens until the test says. */
@TestConfiguration(proxyBeanMethods = false)
public class ManualTime {

    @Bean
    ManualScheduler manualScheduler() {
        return new ManualScheduler();
    }

    @Bean
    Clock clock(ManualScheduler scheduler) {
        return scheduler.clock();
    }

    /** Nothing in a test calls Apple: a stub answers, and lookups run where they are started. */
    @Bean
    StubApple stubApple() {
        return new StubApple();
    }

    @Bean
    @Primary
    AppleSeams stubAppleSeams(StubApple apple) {
        return new AppleSeams(apple, Runnable::run, new ClockWaiter());
    }

    @Bean(HomePlatformWebAutoConfiguration.TICKER)
    LongSupplier ticker(ManualScheduler scheduler) {
        return scheduler.clock().ticker();
    }
}
