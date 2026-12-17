package org.gregochr.home.sonos.config;

import java.time.Clock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.sonos.command.RampIntake;
import org.gregochr.home.sonos.upnp.link.LinkClocks;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The time sources the link and its readers share. */
@Configuration(proxyBeanMethods = false)
public class ClockBeans {

    /**
     * The wall clock and the monotonic ticker, together: the ticker is the platform's one, so every deadline the link
     * makes is on the same instance as the commands' deadlines.
     *
     * @param clock the platform's clock
     * @param ticker the platform's monotonic source
     * @return the pair
     */
    @Bean
    LinkClocks linkClocks(Clock clock, @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return new LinkClocks(clock, ticker);
    }

    /**
     * The intake of ramp requests, against the platform's window for a ramp's {@code startAt} and length.
     *
     * @param window the starter's window
     * @return the intake
     */
    @Bean
    RampIntake rampIntake(RampWindow window) {
        return new RampIntake(window);
    }
}
