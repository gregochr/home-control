package org.gregochr.home.streamcompat;

import java.time.Clock;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The compat service's beans: a descriptor, a manual clock and scheduler, and two registered resources. */
@Configuration(proxyBeanMethods = false)
public class CompatBeans {

    /** The Hue-shaped service's room. */
    public static final ResourceId LOUNGE = id("rooms", "lounge");

    /** The Hue-shaped service's home resource. */
    public static final ResourceId HOME = id("bridge", "home");

    private static ResourceId id(String kind, String key) {
        return new ResourceId(ResourceKey.of("hue"), ResourceKind.of(kind), ResourceKey.of(key));
    }

    @Bean
    ServiceDescriptor serviceDescriptor() {
        return new ServiceDescriptor(ResourceKey.of("hue"));
    }

    @Bean
    CommandExecutor commandExecutor() {
        return (command, context) -> {
            throw new IllegalStateException("The compat service runs no commands");
        };
    }

    @Bean
    FamilyProjection familyProjection() {
        return new FamilyProjection() {
            @Override
            public Object reported(Object reportedState, CommandFamily family) {
                return null;
            }

            @Override
            public boolean settledBy(CommandFamily family, Object settling, Object reported) {
                return false;
            }
        };
    }

    @Bean
    SmartInitializingSingleton registerResources(CommandQueues queues) {
        return () -> {
            queues.register(LOUNGE);
            queues.register(HOME);
        };
    }

    @Bean
    ManualScheduler manualScheduler() {
        return new ManualScheduler();
    }

    @Bean
    Clock manualClock(ManualScheduler scheduler) {
        return scheduler.clock();
    }

    /** The ticker that goes with the manual clock, so the starter does not fall back to the real one. */
    @Bean(HomePlatformWebAutoConfiguration.TICKER)
    LongSupplier homeTicker(ManualScheduler scheduler) {
        return scheduler.clock().ticker();
    }

    @Bean
    Halter recordingHalter() {
        return status -> { };
    }
}
