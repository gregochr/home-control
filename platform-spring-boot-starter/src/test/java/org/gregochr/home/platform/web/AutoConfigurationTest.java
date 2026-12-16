package org.gregochr.home.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.RampWindow;
import org.gregochr.home.platform.core.command.RampPacer;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.fixture.FakeLampExecutor;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.LampSpecs;
import org.gregochr.home.platform.web.health.DevicesHealthIndicator;
import org.gregochr.home.platform.web.lifecycle.ServiceLifecycle;
import org.gregochr.home.platform.web.problem.HomeProblemAdvice;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;

/** What each auto-configuration switches on, and what a service may replace. */
@Tag("spring")
class AutoConfigurationTest {

    private static final ServiceDescriptor LAMP = new ServiceDescriptor(ResourceKey.of("lamp"));

    private final WebApplicationContextRunner web = new WebApplicationContextRunner()
        .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
            HomePlatformWebAutoConfiguration.class, HomePlatformServiceAutoConfiguration.class));

    private WebApplicationContextRunner service() {
        return web.withBean(ServiceDescriptor.class, () -> LAMP).withBean(FakeLampExecutor.class)
            .withBean(FamilyProjection.class, LampSpecs.Projection::new);
    }

    @Test
    void theWebConfigurationAloneGivesTheProblemFiltersAndLivenessButNoServiceParts() {
        web.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(HomeProblemAdvice.class).hasSingleBean(LivenessRegistry.class)
                .hasSingleBean(Halter.class).hasSingleBean(Clock.class).hasSingleBean(Scheduler.class)
                .hasSingleBean(DevicesHealthIndicator.class);
            assertThat(context).doesNotHaveBean(CommandQueues.class).doesNotHaveBean(StateStore.class)
                .doesNotHaveBean(ServiceLifecycle.class).doesNotHaveBean(CommandResponses.class);
        });
    }

    @Test
    void aNonWebApplicationGetsNothing() {
        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(JacksonAutoConfiguration.class,
                HomePlatformWebAutoConfiguration.class, HomePlatformServiceAutoConfiguration.class))
            .run(context -> assertThat(context).doesNotHaveBean(HomeProblemAdvice.class)
                .doesNotHaveBean(LivenessRegistry.class));
    }

    @Test
    void aDescriptorSwitchesOnTheQueuesTheStoreAndTheLifecycle() {
        service().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(CommandQueues.class).hasSingleBean(StateStore.class)
                .hasSingleBean(ServiceLifecycle.class).hasSingleBean(CommandResponses.class);
            assertThat(context.getBean(StateStore.class).seq()).isZero();
        });
    }

    @Test
    void theDefaultSchedulerIsClosedWithTheContext() {
        PlatformScheduler[] seen = new PlatformScheduler[1];
        web.run(context -> seen[0] = context.getBean(PlatformScheduler.class));
        assertThatThrownBy(() -> seen[0].schedule(() -> { }, Duration.ofSeconds(1)))
            .isInstanceOf(RejectedExecutionException.class);
    }

    @Test
    void aServiceMayReplaceTheClockAndTheScheduler() {
        ManualScheduler manual = new ManualScheduler();
        Clock fixed = Clock.fixed(Instant.parse("2026-01-02T03:04:05Z"), ZoneOffset.UTC);
        service().withBean(Scheduler.class, () -> manual).withBean(Clock.class, () -> fixed).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(Scheduler.class)).isSameAs(manual);
            assertThat(context.getBean(Clock.class)).isSameAs(fixed);
            assertThat(context).doesNotHaveBean(PlatformScheduler.class);
        });
    }

    @Test
    void aServiceMayReplaceTheCommandIdSupplier() {
        UUID fixed = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
        Supplier<UUID> supplier = () -> fixed;
        service().withBean(HomePlatformServiceAutoConfiguration.COMMAND_ID_SUPPLIER, Supplier.class, () -> supplier)
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context.getBeansOfType(Supplier.class)).containsValue(supplier);
            });
    }

    @Test
    void aServiceWithoutAnExecutorFailsAtStartup() {
        web.withBean(ServiceDescriptor.class, () -> LAMP).withBean(FamilyProjection.class, LampSpecs.Projection::new)
            .run(context -> assertThat(context.getStartupFailure()).rootCause()
                .isInstanceOf(NoSuchBeanDefinitionException.class));
    }

    @Test
    void aServiceWithoutAProjectionFailsAtStartup() {
        web.withBean(ServiceDescriptor.class, () -> LAMP).withBean(FakeLampExecutor.class)
            .run(context -> assertThat(context.getStartupFailure()).rootCause()
                .isInstanceOf(NoSuchBeanDefinitionException.class));
    }

    @Test
    void theShutdownDrainIsConfigurable() {
        service().withPropertyValues("home.shutdown-drain=3s", "home.allowed-hosts=lounge.ts.net").run(context -> {
            HomePlatformProperties properties = context.getBean(HomePlatformProperties.class);
            assertThat(properties.shutdownDrain()).isEqualTo(Duration.ofSeconds(3));
            assertThat(properties.allowedHosts()).containsExactly("lounge.ts.net");
        });
    }

    @Test
    void anAllowedHostWithAPortFailsAtStartupWithAClearMessage() {
        service().withPropertyValues("home.allowed-hosts=lounge.ts.net:8782").run(context ->
            assertThat(context.getStartupFailure())
                .hasStackTraceContaining("home.allowed-hosts entry 'lounge.ts.net:8782' has a port or a colon"));
    }

    @Test
    void anAllowedHostWithATrailingDotIsAccepted() {
        service().withPropertyValues("home.allowed-hosts=lounge.ts.net.").run(context ->
            assertThat(context.getBean(HomePlatformProperties.class).allowedHosts()).containsExactly("lounge.ts.net."));
    }

    @Test
    void theDefaultsAreEightSecondsAndNoExtraHosts() {
        service().run(context -> {
            HomePlatformProperties properties = context.getBean(HomePlatformProperties.class);
            assertThat(properties.shutdownDrain()).isEqualTo(Duration.ofSeconds(8));
            assertThat(properties.allowedHosts()).isEmpty();
        });
    }

    @Test
    void theRampWindowDefaultsToFourHoursAndAnHourAndIsConfigurable() {
        service().run(context -> {
            HomePlatformProperties properties = context.getBean(HomePlatformProperties.class);
            assertThat(properties.ramps().maxDuration()).isEqualTo(Duration.ofHours(4));
            assertThat(properties.ramps().maxLead()).isEqualTo(Duration.ofHours(1));
            assertThat(context.getBean(RampWindow.class).maxDuration()).isEqualTo(Duration.ofHours(4));
        });
        service().withPropertyValues("home.ramps.max-duration=2h", "home.ramps.max-lead=10m").run(context -> {
            assertThat(context.getBean(HomePlatformProperties.class).ramps().maxLead())
                .isEqualTo(Duration.ofMinutes(10));
            assertThat(context.getBean(RampWindow.class).maxDuration()).isEqualTo(Duration.ofHours(2));
        });
    }

    @Test
    void aNonPositiveRampWindowFailsAtStartup() {
        service().withPropertyValues("home.ramps.max-duration=0s").run(context ->
            assertThat(context.getStartupFailure()).isNotNull());
        service().withPropertyValues("home.ramps.max-lead=-1m").run(context ->
            assertThat(context.getStartupFailure()).isNotNull());
    }

    @Test
    void theTickerDefaultsToTheSystemMonotonicSourceWhateverTheClockIs() {
        Clock offset = Clock.offset(Clock.systemUTC(), Duration.ofDays(400));
        service().withBean(Clock.class, () -> offset).run(context -> {
            LongSupplier ticker = context.getBean(HomePlatformWebAutoConfiguration.TICKER, LongSupplier.class);
            assertThat(Math.abs(ticker.getAsLong() - System.nanoTime())).isLessThan(Duration.ofSeconds(5).toNanos());
            assertThat(context.getBean(QueueDependencies.class).ticker()).isSameAs(ticker);
        });
    }

    @Test
    void aServiceMayReplaceTheTickerAndTheQueuesUseIt() {
        LongSupplier mine = () -> 42L;
        service().withBean(HomePlatformWebAutoConfiguration.TICKER, LongSupplier.class, () -> mine).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(QueueDependencies.class).ticker()).isSameAs(mine);
        });
    }

    @Test
    void aDescriptorGivesTheDeviceReportsAndAWebOnlyApplicationDoesNot() {
        service().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).hasSingleBean(DeviceReports.class);
        });
        web.run(context -> assertThat(context).doesNotHaveBean(DeviceReports.class));
    }

    @Test
    void theDeviceReportsReachTheContextsOwnQueuesAndStore() {
        service().run(context -> {
            DeviceReports reports = context.getBean(DeviceReports.class);
            StateStore store = context.getBean(StateStore.class);
            long before = store.seq();

            reports.register(LampController.lamp("porch"));

            assertThat(store.seq()).isEqualTo(before + 1);
            assertThat(store.snapshot()).containsKey(LampController.lamp("porch").path());
        });
    }

    @Test
    void aServiceWithoutARampPacerHasNoRampRunnerAndStopsAsBefore() {
        service().run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RampRunner.class);
            context.getBean(ServiceLifecycle.class).start();
            context.getBean(ServiceLifecycle.class).stop();
            assertThat(context.getBean(ServiceLifecycle.class).isRunning()).isFalse();
        });
    }

    @Test
    void aRampPacerSwitchesOnTheRunnerAndShuttingDownStopsIt() {
        service().withBean(RampPacer.class, () -> new RampPacer() {
            @Override
            public java.util.Optional<Long> nextCall(RampView ramp, long nowTick) {
                return java.util.Optional.empty();
            }

            @Override
            public java.util.List<RampView> choose(java.util.Collection<RampView> due, long nowTick) {
                return java.util.List.of();
            }
        }).run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(RampRunner.class);
            context.getBean(ServiceLifecycle.class).start();
            assertThat(context.getBean(ServiceLifecycle.class).isRunning()).isTrue();
            context.getBean(ServiceLifecycle.class).stop();
            assertThat(context.getBean(ServiceLifecycle.class).isRunning()).isFalse();
        });
    }
}
