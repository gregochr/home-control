package org.gregochr.home.platform.web.fixture;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.liveness.Halter;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/** A halter that records instead of halting, for tests that keep the real clock and scheduler. */
@TestConfiguration(proxyBeanMethods = false)
public class RecordingHalter {

    private static final List<Integer> HALTS = new CopyOnWriteArrayList<>();

    /**
     * Every status the watchdog asked to halt with.
     *
     * @return a live view of the statuses
     */
    public static List<Integer> halts() {
        return HALTS;
    }

    /**
     * The recording halter.
     *
     * @return the halter
     */
    @Bean
    Halter recordingHalter() {
        return HALTS::add;
    }
}
