package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

/** The reader starts after the queues and stops before them, since a reading registers resources. */
@Tag("spring")
class ListLifecycleTest {

    @TempDir
    Path directory;

    @Test
    void theReaderRunsWhileTheApplicationDoesAndDependsOnTheQueuesLifecycle() {
        ManualScheduler scheduler;
        try (ConfigurableApplicationContext context = AppRunner.builder(directory.resolve("none")).run()) {
            scheduler = context.getBean(ManualScheduler.class);
            ListLifecycle lifecycle = context.getBean(ListLifecycle.class);
            assertThat(lifecycle.isRunning()).isTrue();
            assertThat(context.getBeanFactory().getDependenciesForBean("listLifecycle"))
                .contains("serviceLifecycle");
            assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);

            lifecycle.stop();

            assertThat(lifecycle.isRunning()).isFalse();
            scheduler.advance(Duration.ofSeconds(30));
            assertThat(scheduler.failures()).isEmpty();
        }
    }
}
