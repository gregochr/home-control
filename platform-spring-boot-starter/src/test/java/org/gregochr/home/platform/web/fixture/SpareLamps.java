package org.gregochr.home.platform.web.fixture;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** Registers {@code s01} to {@code s16}, so each test can use a lamp (and so a command queue) of its own. */
@TestConfiguration(proxyBeanMethods = false)
public class SpareLamps {

    /** How many spare lamps there are. */
    public static final int COUNT = 16;

    /**
     * Names a spare lamp.
     *
     * @param number from 1 to {@link #COUNT}
     * @return its key, such as {@code s03}
     */
    public static String lamp(int number) {
        return String.format("s%02d", number);
    }

    /**
     * Registers the spares once the queues exist.
     *
     * @param queues the service's queues
     * @return the initializer
     */
    @Bean
    SmartInitializingSingleton registerSpareLamps(CommandQueues queues) {
        return () -> {
            for (int number = 1; number <= COUNT; number++) {
                queues.register(LampController.lamp(lamp(number)));
            }
        };
    }
}
