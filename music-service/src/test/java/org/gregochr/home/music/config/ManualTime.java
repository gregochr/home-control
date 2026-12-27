package org.gregochr.home.music.config;

import java.time.Clock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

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

    @Bean(HomePlatformWebAutoConfiguration.TICKER)
    LongSupplier ticker(ManualScheduler scheduler) {
        return scheduler.clock().ticker();
    }
}
