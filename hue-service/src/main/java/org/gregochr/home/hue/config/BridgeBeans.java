package org.gregochr.home.hue.config;

import java.time.Clock;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;
import org.gregochr.home.hue.bridge.AppKey;
import org.gregochr.home.hue.bridge.AppKeyFile;
import org.gregochr.home.hue.bridge.BridgeCache;
import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeEndpoint;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeHttpClients;
import org.gregochr.home.hue.bridge.BridgeLimiter;
import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.bridge.BridgeSettings;
import org.gregochr.home.hue.bridge.BridgeTime;
import org.gregochr.home.hue.bridge.BridgeTimings;
import org.gregochr.home.hue.bridge.BridgeTrust;
import org.gregochr.home.hue.bridge.MonitorEnvironment;
import org.gregochr.home.hue.bridge.MonitorSettings;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/**
 * Wires the bridge side of hue-service: its settings, the app key, the client, the cache, the status component and
 * the monitor. It only delegates: every rule lives in a plain class.
 */
@Configuration(proxyBeanMethods = false)
public class BridgeBeans {

    /**
     * The bridge's address, ID and pin, checked.
     *
     * @param properties the {@code hue} section
     * @return the settings
     */
    @Bean
    BridgeSettings bridgeSettings(HueProperties properties) {
        return BridgeSettings.of(properties.bridgeIp(), properties.bridgeId(), properties.tls().pinSha256());
    }

    /**
     * The app key, read once from its file. It is the only source: no property or environment variable can supply
     * it, and its {@code toString()} is {@code [redacted]}.
     *
     * @param properties the {@code hue} section, for the file's path
     * @return the key
     */
    @Bean
    AppKey appKey(HueProperties properties) {
        return AppKeyFile.read(properties.appKeyFile());
    }

    /**
     * Every duration and size the bridge client uses.
     *
     * @return the production values
     */
    @Bean
    BridgeTimings bridgeTimings() {
        return BridgeTimings.defaults();
    }

    /**
     * Where the bridge is, on its HTTPS port.
     *
     * @param settings the bridge's address
     * @param appKey the key
     * @return the endpoint
     */
    @Bean
    BridgeEndpoint bridgeEndpoint(BridgeSettings settings, AppKey appKey) {
        return BridgeEndpoint.of(settings, appKey);
    }

    /**
     * The spacing limiter every bridge call goes through.
     *
     * @param ticker the platform's monotonic ticker
     * @return the limiter
     */
    @Bean
    BridgeLimiter bridgeLimiter(@Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker) {
        return BridgeLimiter.standard(ticker, new ClockWaiter());
    }

    /**
     * The bridge client, on HTTP clients that trust only the bundled root or the configured pin.
     *
     * @param settings the bridge's address, ID and pin
     * @param endpoint where the bridge is
     * @param timings the durations
     * @param clock the platform's wall clock, for certificate dates only
     * @param ticker the platform's monotonic ticker
     * @param limiter the one limiter
     * @return the client
     */
    @Bean
    BridgeClient bridgeClient(BridgeSettings settings, BridgeEndpoint endpoint, BridgeTimings timings, Clock clock,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, BridgeLimiter limiter) {
        BridgeTime time = new BridgeTime(clock, ticker, new ClockWaiter(), RandomGenerator.getDefault());
        return new BridgeClient(BridgeHttpClients.create(new BridgeTrust(settings, clock), timings.connect()),
            endpoint, timings, time, limiter);
    }

    /**
     * The bridge's resources as the cache last saw them.
     *
     * @param settings the bridge's ID, which the cache checks
     * @return the cache
     */
    @Bean
    BridgeCache bridgeCache(BridgeSettings settings) {
        return new BridgeCache(settings.bridgeId());
    }

    /**
     * Decides whether the bridge is online from every call's result, and tells the catalogue service.
     *
     * @param service the catalogue service
     * @return the health component
     */
    @Bean
    BridgeHealth bridgeHealth(CatalogueService service) {
        return new BridgeHealth(service);
    }

    /**
     * Everything the monitor takes from its surroundings.
     *
     * @param ticker the platform's monotonic ticker
     * @param scheduler the platform's scheduler
     * @param liveness where the loop registers its liveness check
     * @return the environment
     */
    @Bean
    MonitorEnvironment monitorEnvironment(@Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker,
            Scheduler scheduler, LivenessRegistry liveness) {
        return new MonitorEnvironment(ticker, new ClockWaiter(), RandomGenerator.getDefault(), scheduler,
            liveness);
    }

    /**
     * The event stream, the liveness probe and reconciliation. It is closed by {@link MonitorLifecycle}, before the
     * queues drain, and not by the context.
     *
     * @param client the bridge client
     * @param cache the cache to keep
     * @param health the status component
     * @param environment the clock, scheduler and so on
     * @return the monitor
     */
    @Bean(destroyMethod = "")
    BridgeMonitor bridgeMonitor(BridgeClient client, BridgeCache cache, BridgeHealth health,
            MonitorEnvironment environment) {
        return new BridgeMonitor(client, cache, health, MonitorSettings.defaults(), environment);
    }

    /**
     * Starts the monitor when the application is up and stops it before the queues drain.
     *
     * @param monitor the monitor
     * @return the lifecycle
     */
    @Bean
    @DependsOn("serviceLifecycle")
    MonitorLifecycle monitorLifecycle(BridgeMonitor monitor) {
        return new MonitorLifecycle(monitor);
    }
}
