package org.gregochr.home.platform.web.fixture;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The lamp service's beans: its descriptor, a scripted executor, and two registered lamps. Tests that build their
 * own application import this instead of scanning the fixture package.
 */
@Configuration(proxyBeanMethods = false)
public class LampBeans {

    /** The two lamps the service registers. */
    public static final String[] LAMPS = {"desk", "hall"};

    /**
     * Declares the service, which switches on the service auto-configuration.
     *
     * @return the descriptor
     */
    @Bean
    ServiceDescriptor serviceDescriptor() {
        return new ServiceDescriptor(ResourceKey.of("lamp"));
    }

    /**
     * The scripted executor, which is the service's {@code CommandExecutor}.
     *
     * @return the executor
     */
    @Bean
    FakeLampExecutor fakeLampExecutor() {
        return new FakeLampExecutor();
    }

    /**
     * How the service reads reported state.
     *
     * @return the projection
     */
    @Bean
    FamilyProjection familyProjection() {
        return new LampSpecs.Projection();
    }

    /**
     * Registers the lamps once the queues exist.
     *
     * @param queues the service's queues
     * @return the initializer
     */
    @Bean
    SmartInitializingSingleton registerLamps(CommandQueues queues) {
        return () -> {
            for (String lamp : LAMPS) {
                queues.register(LampController.lamp(lamp));
            }
        };
    }
}
