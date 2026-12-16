package org.gregochr.home.platform.web;

import java.time.Clock;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.AvailabilityCheck;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.command.RampWatch;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.command.QueueConfig;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.web.endpoint.CommandController;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.endpoint.EventsController;
import org.gregochr.home.platform.web.endpoint.StateController;
import org.gregochr.home.platform.web.lifecycle.ServiceLifecycle;
import org.gregochr.home.platform.web.lifecycle.WatchdogLifecycle;
import org.gregochr.home.platform.web.openapi.ApiSummaries;
import org.gregochr.home.platform.web.openapi.PlatformOpenApi;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.gregochr.home.platform.web.sse.SubscriberSlots;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a device service gets on top of {@link HomePlatformWebAutoConfiguration}: the command queues, the state
 * store, the {@code /v1} endpoints and the lifecycle that runs and stops them. It switches on when the application
 * declares a {@link ServiceDescriptor}.
 *
 * <p>The service must supply a {@link CommandExecutor} and a {@link FamilyProjection}; neither has a condition, so
 * a service that forgets one fails at startup instead of at its first command. It may supply a
 * {@link QueueConfig}, an {@link AvailabilityCheck} and a {@code homeCommandIdSupplier}, which default to the
 * standard timings, "never offline" and random UUIDs. It registers its resources, and reports and publishes
 * what its devices tell it, through the {@link DeviceReports} bean, before the application is up or later; it never
 * holds the queues or the store itself, except to enqueue commands and to serve its endpoints.
 */
@AutoConfiguration(after = HomePlatformWebAutoConfiguration.class)
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
@ConditionalOnBean(ServiceDescriptor.class)
public class HomePlatformServiceAutoConfiguration {

    /** The name of the bean that makes command IDs, which tests replace to get repeatable ones. */
    public static final String COMMAND_ID_SUPPLIER = "homeCommandIdSupplier";

    /** The shared collaborators of the queues, bundled to keep the bean methods short. */
    record Seams(StateStore store, Clock clock, LongSupplier ticker, Scheduler scheduler,
            LivenessRegistry liveness) {
    }

    /** The state store, the command queues and what they are built from. */
    @Configuration(proxyBeanMethods = false)
    static class QueueConfiguration {

        @Bean
        StateStore stateStore(ServiceDescriptor descriptor, Clock clock,
                @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, Scheduler scheduler) {
            return new StateStore(descriptor.service(), clock, ticker, scheduler, UUID.randomUUID());
        }

        @Bean
        @ConditionalOnMissingBean
        QueueConfig queueConfig() {
            return QueueConfig.DEFAULT;
        }

        @Bean
        @ConditionalOnMissingBean
        AvailabilityCheck availabilityCheck() {
            return (resource, cached) -> false;
        }

        @Bean(COMMAND_ID_SUPPLIER)
        @ConditionalOnMissingBean(name = COMMAND_ID_SUPPLIER)
        Supplier<UUID> commandIdSupplier() {
            return UUID::randomUUID;
        }

        @Bean
        Seams queueSeams(StateStore store, Clock clock,
                @Qualifier(HomePlatformWebAutoConfiguration.TICKER) LongSupplier ticker, Scheduler scheduler,
                LivenessRegistry liveness) {
            return new Seams(store, clock, ticker, scheduler, liveness);
        }

        @Bean
        QueueDependencies queueDependencies(Seams seams, CommandExecutor executor, FamilyProjection projection,
                AvailabilityCheck availability, @Qualifier(COMMAND_ID_SUPPLIER) Supplier<UUID> ids) {
            return new QueueDependencies(seams.store(), seams.clock(), seams.scheduler(), executor, projection,
                availability, seams.liveness(), Thread.ofVirtual().name("command-worker-", 0).factory(), ids,
                seams.ticker());
        }

        @Bean
        CommandQueues commandQueues(QueueDependencies dependencies, QueueConfig config) {
            return new CommandQueues(dependencies, config);
        }

        @Bean
        RampWindow rampWindow(Clock clock, HomePlatformProperties properties) {
            return new RampWindow(clock, properties.ramps().maxLead(), properties.ramps().maxDuration());
        }
    }

    /**
     * What a service's device layer reports into. The bean is lazy about the queues (the executor that the queues
     * are built from needs the service's assembler, which needs these reports), so it takes an
     * {@link ObjectProvider} and resolves it on first use. It has no {@code @ConditionalOnMissingBean}, deliberately:
     * a service must not replace the platform's path to the queues and the store, since that is what keeps settling
     * and the order of {@code seq}. A test that wants a different one builds it with {@link DeviceReports#of}.
     */
    @Configuration(proxyBeanMethods = false)
    static class DeviceConfiguration {

        @Bean
        DeviceReports deviceReports(ObjectProvider<CommandQueues> queues) {
            return DeviceReports.of(queues::getObject);
        }
    }

    /** The {@code /v1} endpoints and what they share. */
    @Configuration(proxyBeanMethods = false)
    static class EndpointConfiguration {

        @Bean
        EventCodec eventCodec(JsonMapper mapper) {
            return new EventCodec(mapper);
        }

        @Bean
        CommandResponses commandResponses(CommandQueues queues) {
            return new CommandResponses(queues);
        }

        @Bean
        SubscriberSlots subscriberSlots() {
            return new SubscriberSlots();
        }

        @Bean
        SseSessions sseSessions() {
            return new SseSessions();
        }

        @Bean
        StateController stateController(StateStore store, ServiceDescriptor descriptor) {
            return new StateController(store, descriptor);
        }

        @Bean
        CommandController commandController(CommandQueues queues, CommandResponses responses) {
            return new CommandController(queues, responses);
        }

        @Bean
        EventsController eventsController(StateStore store, EventCodec codec, SubscriberSlots slots,
                SseSessions sessions) {
            return new EventsController(store, codec, slots, sessions);
        }
    }

    /** The platform's OpenAPI metadata, only where springdoc is on the classpath (a service's tests, not the jar). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(OpenApiCustomizer.class)
    static class OpenApiConfiguration {

        @Bean
        PlatformOpenApi platformOpenApi(ServiceDescriptor descriptor, ObjectProvider<ApiSummaries> summaries) {
            return new PlatformOpenApi(descriptor, summaries.getIfAvailable(() -> ApiSummaries.NONE));
        }
    }

    /**
     * The ramp runner, built only when the service supplies a {@link RampPacer} (STEP-9 2.3, ADR-0033). A service with
     * none has no runner, and its ramp commands, if it had any, would fail: the platform alone adds no ramp.
     */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnBean(RampPacer.class)
    static class RampConfiguration {

        @Bean
        RampRunner rampRunner(CommandQueues queues, QueueDependencies dependencies, RampPacer pacer,
                ObjectProvider<RampWatch> watch) {
            return new RampRunner(queues, dependencies, pacer, watch.getIfAvailable(() -> RampWatch.NEVER));
        }
    }

    /** Starts the workers and brings everything down in order. */
    @Configuration(proxyBeanMethods = false)
    static class LifecycleConfiguration {

        @Bean
        ServiceLifecycle serviceLifecycle(CommandQueues queues, CommandResponses responses, SseSessions sessions,
                WatchdogLifecycle watchdog, HomePlatformProperties properties, ObjectProvider<RampRunner> ramps) {
            return new ServiceLifecycle(queues, responses, sessions, watchdog, properties.shutdownDrain(),
                ramps.getIfAvailable());
        }
    }
}
