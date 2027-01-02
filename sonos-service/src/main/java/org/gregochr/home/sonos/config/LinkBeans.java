package org.gregochr.home.sonos.config;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.ModelReader;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosSettings;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.LinkClocks;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.gregochr.home.sonos.upnp.link.SpeakerAddresses;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/**
 * Wires the speaker side of sonos-service: the link, its threads, what listens to it, and its lifecycles. It only
 * delegates: every rule lives in a plain class. The network itself ({@link SsdpChannel}, the route, the address
 * policy and {@link LinkSettings}) comes from {@link NetworkBeans}, or from a test.
 */
@Configuration(proxyBeanMethods = false)
public class LinkBeans {

    private static final Duration FAVOURITES_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration MODEL_TIMEOUT = Duration.ofSeconds(5);

    /**
     * The check every speaker address goes through.
     *
     * @return the check
     */
    @Bean
    SpeakerAddresses speakerAddresses() {
        return new SpeakerAddresses();
    }

    /**
     * The link's threads: virtual, and marked, so that nothing it runs can take a household lock. They are
     * stopped with the context; a task that is still running is interrupted.
     *
     * @return the executor
     */
    @Bean(name = "linkExecutor", destroyMethod = "shutdownNow")
    ExecutorService linkExecutor() {
        return Executors.newThreadPerTaskExecutor(LinkThreads.marking(
            Thread.ofVirtual().name("sonos-link-", 0).factory()));
    }

    /**
     * The link to the speakers. It is closed by the context after {@link LinkLifecycle} and {@link LinkShutdown}
     * have stopped it.
     *
     * @param settings the link's configuration
     * @param clocks the wall clock and the monotonic ticker
     * @param scheduler the platform's scheduler
     * @param linkExecutor runs the link's work
     * @param channel the SSDP socket
     * @param addresses the address check
     * @param policy which speaker addresses are accepted
     * @return the link
     */
    @Bean
    SonosLink sonosLink(LinkSettings settings, LinkClocks clocks, Scheduler scheduler, ExecutorService linkExecutor,
            SsdpChannel channel, SpeakerAddresses addresses, SpeakerEndpointPolicy policy) {
        return SonosLink.create(settings, clocks, scheduler, linkExecutor, channel, addresses, policy);
    }

    /**
     * The speakers, as the service sees them.
     *
     * @param link the link
     * @return its transport
     */
    @Bean
    SonosTransport sonosTransport(SonosLink link) {
        return link.transport();
    }

    /**
     * Keeps the favourites list fresh for the catalogue.
     *
     * @param transport the speakers
     * @param linkExecutor runs the reads
     * @param ticker the platform's monotonic source
     * @param states takes each list
     * @param link says whether a change of the favourites would be heard
     * @return the cache
     */
    @Bean
    FavouritesCache favouritesCache(SonosTransport transport, ExecutorService linkExecutor,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker,
            RoomStates states, SonosLink link) {
        return new FavouritesCache(linkExecutor, transport::favourites, ticker, FAVOURITES_TIMEOUT,
            () -> states.favourites().reading(link::browsedUnderALiveSubscription, link::favouritesLosses,
                link::favouritesHeard, link::favouritesRead));
    }

    /**
     * Reads each speaker's model once.
     *
     * @param transport the speakers
     * @param linkExecutor runs the reads
     * @param ticker the platform's monotonic source
     * @param states takes each model
     * @return the reader
     */
    @Bean
    ModelReader modelReader(SonosTransport transport, ExecutorService linkExecutor,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker,
            RoomStates states) {
        return new ModelReader(linkExecutor, transport::model, ticker, MODEL_TIMEOUT, states::modelRead);
    }

    /**
     * Once every bean exists, and before the link starts: registers {@code household/home}, lets the assembler,
     * the favourites cache and the model reader hear the link, and registers the link's liveness checks. It
     * cannot happen when the assembler is built: registering goes through the platform's
     * {@code DeviceReports}, which need the queues, which need the executor, which needs the assembler.
     *
     * @param states the assembler
     * @param favourites the favourites cache
     * @param models the model reader
     * @param transport the speakers
     * @param link the link, whose liveness checks are registered
     * @param liveness where the checks are registered
     * @return the initializer
     */
    @Bean
    SmartInitializingSingleton startAssembler(RoomStates states, FavouritesCache favourites, ModelReader models,
            SonosTransport transport, SonosLink link, LivenessRegistry liveness) {
        return () -> {
            transport.addListener(states);
            transport.addListener(favourites);
            transport.addListener(models);
            liveness.register(SonosLink.LINK_CHECK, link::linkLiveness);
            liveness.register(SonosLink.LISTENER_CHECK, link::listenerLiveness);
            states.start();
        };
    }

    /**
     * How many players and subscriptions there are, for the informational {@code devices} health component.
     *
     * @param link the link
     * @return the provider
     */
    @Bean
    DeviceStatusProvider deviceStatusProvider(SonosLink link) {
        return () -> {
            DeviceStatus status = link.transport().status();
            return Map.of("players", status.players(), "online", status.online(), "apiDisabled",
                status.apiDisabled(), "subscriptions", status.subscriptions(), "eventsSilent",
                status.eventsSilent());
        };
    }

    /**
     * Starts the link and the favourites poll when the application is up, and stops them before the queues drain.
     *
     * @param link the link
     * @param favourites the favourites cache
     * @param scheduler the platform's scheduler
     * @param settings the owner's configuration
     * @return the lifecycle
     */
    @Bean
    @DependsOn("serviceLifecycle")
    LinkLifecycle linkLifecycle(SonosLink link, FavouritesCache favourites, Scheduler scheduler,
            SonosSettings settings) {
        return new LinkLifecycle(link, favourites, scheduler, settings.favouritesRefresh());
    }

    /**
     * Unsubscribes and stops the listener once the queues have drained.
     *
     * @param link the link
     * @return the lifecycle
     */
    @Bean
    LinkShutdown linkShutdown(SonosLink link) {
        return new LinkShutdown(link);
    }
}
