package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;

import org.gregochr.home.music.apple.StubApple;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;

/** Apple is started with the application and stopped before the queues, since a name that arrives is reported. */
@Tag("spring")
class AppleLifecycleTest {

    @TempDir
    Path directory;

    @Test
    void itRunsWhileTheApplicationDoesAndDependsOnTheQueuesLifecycle() {
        try (ConfigurableApplicationContext context = AppRunner.builder(directory.resolve("none"),
                "music.country=gb").run()) {
            AppleLifecycle lifecycle = context.getBean(AppleLifecycle.class);
            assertThat(lifecycle.isRunning()).isTrue();
            assertThat(context.getBeanFactory().getDependenciesForBean("appleLifecycle")).contains("serviceLifecycle");
            assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);

            lifecycle.stop();
            context.getBean(ManualScheduler.class).advance(Duration.ofDays(2));

            assertThat(lifecycle.isRunning()).isFalse();
            assertThat(context.getBean(StubApple.class).asked).isEmpty();
        }
    }
}
