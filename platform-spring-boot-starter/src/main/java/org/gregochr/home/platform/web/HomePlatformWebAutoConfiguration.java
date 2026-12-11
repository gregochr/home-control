package org.gregochr.home.platform.web;

import java.time.Clock;
import java.util.EnumSet;
import java.util.function.LongSupplier;

import jakarta.servlet.DispatcherType;

import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.liveness.Watchdog;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.platform.web.filter.BodyLimitFilter;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.gregochr.home.platform.web.filter.EmptyBodyFilter;
import org.gregochr.home.platform.web.filter.OriginRejectingFilter;
import org.gregochr.home.platform.web.filter.ProblemWriter;
import org.gregochr.home.platform.web.health.DevicesHealthIndicator;
import org.gregochr.home.platform.web.health.LivenessBridge;
import org.gregochr.home.platform.web.lifecycle.WatchdogLifecycle;
import org.gregochr.home.platform.web.problem.HomeErrorController;
import org.gregochr.home.platform.web.problem.HomeProblemAdvice;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import tools.jackson.databind.json.JsonMapper;

/**
 * What every service and the deck adapter get: problem JSON, the error controller, the filters, the liveness
 * registry and its bridge to Boot's availability, the watchdog, and the {@code Clock} and {@code Scheduler}
 * seams. It is also listed for {@code @WebMvcTest} slices, so a service's controller tests see the same advice
 * and filters as the running service.
 *
 * <p>It is split into small nested configurations by concern, which Spring processes as member classes.
 */
@AutoConfiguration(before = {WebMvcAutoConfiguration.class, ErrorMvcAutoConfiguration.class})
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@EnableConfigurationProperties(HomePlatformProperties.class)
public class HomePlatformWebAutoConfiguration {

    /** The name of the bean that is the monotonic ticker, which a service with a clock of its own replaces. */
    public static final String TICKER = "homeTicker";

    /** The time seams: tests replace them with a manual clock and scheduler. */
    @Configuration(proxyBeanMethods = false)
    static class TimeConfiguration {

        @Bean
        @ConditionalOnMissingBean
        Clock clock() {
            return Clock.systemUTC();
        }

        /**
         * The monotonic source every elapsed time and deadline is measured on, {@link Ticker#system()}. A service
         * that supplies a {@link Clock} of its own (offset, or stepping in ticks) supplies a bean of this name too,
         * or its durations would silently be measured on that clock.
         */
        @Bean(TICKER)
        @ConditionalOnMissingBean(name = TICKER)
        LongSupplier ticker() {
            return Ticker.system();
        }

        @Bean
        @ConditionalOnMissingBean
        Scheduler scheduler() {
            return new PlatformScheduler();
        }
    }

    /** Problem JSON for controllers, the framework and the container's error pages. */
    @Configuration(proxyBeanMethods = false)
    static class ProblemConfiguration {

        @Bean
        HomeProblemAdvice homeProblemAdvice() {
            return new HomeProblemAdvice();
        }

        @Bean
        HomeErrorController homeErrorController() {
            return new HomeErrorController();
        }

        @Bean
        ProblemWriter problemWriter(JsonMapper mapper) {
            return new ProblemWriter(mapper);
        }
    }

    /**
     * The four filters, registered for every path, with the Origin and Host gate first. They start two places after
     * the highest precedence. The highest is Boot's character-encoding filter and a client application's own filter
     * (admin-app's security headers), so those headers are already on the Origin filter's 403, a response written
     * without calling the chain. The next place, {@code HIGHEST_PRECEDENCE + 1}, is Boot's own observation filter
     * ({@code ServerHttpObservationFilter}), which is kept before these four so that it sees every request they
     * answer, including the Origin filter's 403.
     */
    @Configuration(proxyBeanMethods = false)
    static class FilterConfiguration {

        @Bean
        FilterRegistrationBean<OriginRejectingFilter> originRejectingFilter(ProblemWriter writer,
                HomePlatformProperties properties) {
            FilterRegistrationBean<OriginRejectingFilter> registration = new FilterRegistrationBean<>(
                new OriginRejectingFilter(writer, properties.allowedHosts()));
            registration.setDispatcherTypes(EnumSet.allOf(DispatcherType.class));
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 2);
            return registration;
        }

        @Bean
        FilterRegistrationBean<ClientIdFilter> clientIdFilter() {
            FilterRegistrationBean<ClientIdFilter> registration = new FilterRegistrationBean<>(
                new ClientIdFilter());
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 3);
            return registration;
        }

        @Bean
        FilterRegistrationBean<BodyLimitFilter> bodyLimitFilter(ProblemWriter writer) {
            FilterRegistrationBean<BodyLimitFilter> registration = new FilterRegistrationBean<>(
                new BodyLimitFilter(writer));
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 4);
            return registration;
        }

        @Bean
        FilterRegistrationBean<EmptyBodyFilter> emptyBodyFilter() {
            FilterRegistrationBean<EmptyBodyFilter> registration = new FilterRegistrationBean<>(
                new EmptyBodyFilter());
            registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 5);
            return registration;
        }
    }

    /** Liveness: the registry, the watchdog that halts a wedged process, and the two health contributions. */
    @Configuration(proxyBeanMethods = false)
    static class LivenessConfiguration {

        @Bean
        @ConditionalOnMissingBean
        LivenessRegistry livenessRegistry() {
            return new LivenessRegistry();
        }

        @Bean
        LivenessBridge livenessBridge(LivenessRegistry registry, ApplicationEventPublisher publisher) {
            LivenessBridge bridge = new LivenessBridge(publisher);
            registry.addListener(bridge);
            return bridge;
        }

        @Bean
        @ConditionalOnMissingBean
        Halter halter() {
            return Runtime.getRuntime()::halt;
        }

        /**
         * The watchdog runs on a thread of its own ({@code home-watchdog}), not the shared scheduler: a timer task
         * that blocks on a queue lock held for ever would otherwise starve the one thing that notices.
         */
        @Bean
        @ConditionalOnMissingBean
        Watchdog watchdog(LivenessRegistry registry, @Qualifier(TICKER) LongSupplier ticker, Halter halter) {
            return Watchdog.onOwnThread(registry, ticker, halter);
        }

        @Bean
        WatchdogLifecycle watchdogLifecycle(Watchdog watchdog) {
            return new WatchdogLifecycle(watchdog);
        }

        @Bean
        DevicesHealthIndicator devicesHealthIndicator(ObjectProvider<DeviceStatusProvider> provider) {
            return new DevicesHealthIndicator(provider::getIfAvailable);
        }
    }
}
