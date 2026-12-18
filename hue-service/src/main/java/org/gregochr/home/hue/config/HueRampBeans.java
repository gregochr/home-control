package org.gregochr.home.hue.config;

import java.util.function.LongSupplier;

import org.gregochr.home.hue.bridge.BridgeLimiter;
import org.gregochr.home.hue.command.HueRampPacer;
import org.gregochr.home.hue.command.HueRampWatch;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The beans that turn Hue ramps on (STEP-9 2.3): the pacer the platform's ramp runner is built from, and the watch. */
@Configuration(proxyBeanMethods = false)
public class HueRampBeans {

    /**
     * The bridge-wide budget of ramp calls. Supplying it is what turns ramps on: the platform builds its ramp runner
     * only when a service has a pacer (STEP-9 2.3).
     *
     * @param limiter the bridge's one limiter
     * @return the pacer
     */
    @Bean
    HueRampPacer hueRampPacer(BridgeLimiter limiter) {
        return new HueRampPacer(limiter);
    }

    /**
     * Tells a ramp's own reports from a change made from outside.
     *
     * @param ticker the service's monotonic ticker
     * @return the watch
     */
    @Bean
    RampWatch hueRampWatch(@Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new HueRampWatch(ticker);
    }
}
