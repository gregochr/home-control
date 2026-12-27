package org.gregochr.home.music.config;

import java.util.List;
import java.util.function.LongSupplier;

import org.gregochr.home.music.library.LibraryKinds;
import org.gregochr.home.music.library.LibraryService;
import org.gregochr.home.music.library.ListFile;
import org.gregochr.home.music.library.ListReader;
import org.gregochr.home.music.provider.AppleMusicProvider;
import org.gregochr.home.music.provider.GlobalPlayerProvider;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;

/** Wires music-service. It only delegates: every rule lives in a plain class. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MusicProperties.class)
public class MusicBeans {

    /**
     * Declares the service, which switches on the platform's state store and {@code /v1} endpoints.
     *
     * @return the descriptor
     */
    @Bean
    ServiceDescriptor serviceDescriptor() {
        return new ServiceDescriptor(LibraryKinds.SERVICE);
    }

    /**
     * The executor and the projection, which refuse everything.
     *
     * @return the refusals
     */
    @Bean
    NoCommands noCommands() {
        return new NoCommands();
    }

    /**
     * The served list.
     *
     * @param reports where its work goes
     * @return the service
     */
    @Bean
    LibraryService libraryService(DeviceReports reports) {
        return new LibraryService(List.of(new AppleMusicProvider(), new GlobalPlayerProvider()), reports);
    }

    /**
     * Registers {@code library/home} once every bean exists, and so before the reader starts. It cannot happen when
     * the service is built: registering needs the queues.
     *
     * @param library the service
     * @return the initializer
     */
    @Bean
    SmartInitializingSingleton registerHome(LibraryService library) {
        return library::start;
    }

    @Bean
    ListReader listReader(MusicProperties properties, LibraryService library, Scheduler scheduler,
            @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, LivenessRegistry liveness) {
        return new ListReader(new ListFile(properties.file()), library, scheduler, ticker, properties.readPeriod(),
            liveness);
    }

    @Bean
    @DependsOn("serviceLifecycle")
    ListLifecycle listLifecycle(ListReader reader) {
        return new ListLifecycle(reader);
    }

    /**
     * The summaries and schemas for the OpenAPI document.
     *
     * @return the summaries
     */
    @Bean
    ApiSummaries apiSummaries() {
        return MusicApiSchemas.summaries();
    }
}
