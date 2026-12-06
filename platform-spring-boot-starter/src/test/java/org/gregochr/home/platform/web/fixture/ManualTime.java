package org.gregochr.home.platform.web.fixture;

import java.time.Clock;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.List;

import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * Replaces the platform's clock and scheduler with a manual pair, and the halter with one that only records, so a
 * test decides when time passes and never stops the test JVM.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ManualTime {

    /** Every status the watchdog asked the halter to halt with. */
    public static final List<Integer> HALTS = new CopyOnWriteArrayList<>();

    /**
     * The manual scheduler, which is also the {@code Scheduler} bean.
     *
     * @return the scheduler
     */
    @Bean
    ManualScheduler manualScheduler() {
        return new ManualScheduler();
    }

    /**
     * The scheduler's clock, which is also the {@code Clock} bean.
     *
     * @param scheduler the manual scheduler
     * @return its clock
     */
    @Bean
    Clock manualClock(ManualScheduler scheduler) {
        return scheduler.clock();
    }

    /**
     * A halter that records instead of halting.
     *
     * @return the halter
     */
    @Bean
    Halter recordingHalter() {
        return HALTS::add;
    }
}
