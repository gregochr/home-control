package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.gregochr.home.music.apple.StubApple;
import org.gregochr.home.music.library.LibraryService;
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
    void itRunsWhileTheApplicationDoesAndDependsOnTheQueuesLifecycle() throws IOException {
        Path list = Files.writeString(directory.resolve("music.yaml"),
            "entries:\n  album: { name: Album, item: { provider: apple-music, type: album, id: 1 } }\n");
        try (ConfigurableApplicationContext context = AppRunner.builder(list, "music.country=gb").run()) {
            AppleLifecycle lifecycle = context.getBean(AppleLifecycle.class);
            assertThat(lifecycle.isRunning()).isTrue();
            assertThat(context.getBeanFactory().getDependenciesForBean("appleLifecycle")).contains("serviceLifecycle");
            assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);

            lifecycle.stop();
            // The list is read after this, with an album in it.
            context.getBean(ManualScheduler.class).advance(Duration.ofSeconds(30));

            assertThat(lifecycle.isRunning()).isFalse();
            assertThat(context.getBean(LibraryService.class).catalogue().entries()).hasSize(1);
            assertThat(context.getBean(StubApple.class).asked).isEmpty();
        }
    }
}
