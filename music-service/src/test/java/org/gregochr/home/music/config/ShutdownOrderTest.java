package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;

import org.gregochr.home.music.library.LibraryKinds;
import org.gregochr.home.music.library.ListReader;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * On shutdown the reader stops <strong>before</strong> the command queues drain: a reading registers and reports
 * resources, which a service that is shutting down no longer takes.
 */
@Tag("spring")
class ShutdownOrderTest {

    private static final ResourceId PROBE = LibraryKinds.entry(ResourceKey.of("probe"));

    /** What a command saw when it was enqueued from inside the reader's stop. */
    private static final List<ProblemType> SEEN_BY_THE_READER = new CopyOnWriteArrayList<>();

    @TempDir
    Path directory;

    private static void probe(CommandQueues queues) {
        try {
            queues.enqueue(PROBE, FakeCommandSpec.named("probe").build(), "probe");
        } catch (CommandRejectedException refused) {
            SEEN_BY_THE_READER.add(refused.problem().type());
        }
    }

    /** A reader whose stop, which cancels its task, tries to enqueue a command and notes why that was refused. */
    @TestConfiguration(proxyBeanMethods = false)
    static class ProbingReader {

        @Bean
        @Primary
        ListReader probingReader(ManualScheduler scheduler, ObjectProvider<CommandQueues> queues) {
            Scheduler probing = new Scheduler() {
                @Override
                public ScheduledHandle schedule(Runnable task, Duration delay) {
                    return () -> probe(queues.getObject());
                }

                @Override
                public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
                    return scheduler.scheduleAtFixedRate(task, initialDelay, period);
                }
            };
            LongSupplier ticker = scheduler.clock().ticker();
            return new ListReader(() -> null, read -> { }, probing, ticker,
                Duration.ofSeconds(3), new LivenessRegistry());
        }
    }

    @Test
    void theReaderIsStoppedWhileTheQueuesStillAcceptCommands() {
        SEEN_BY_THE_READER.clear();
        ConfigurableApplicationContext context = AppRunner.builder(directory.resolve("none"))
            .sources(ProbingReader.class).run();
        CommandQueues queues = context.getBean(CommandQueues.class);
        context.close();

        // Never registered, so refused as unknown while the queues accept, and for the shutdown once they do not.
        assertThat(SEEN_BY_THE_READER).containsExactly(ProblemType.UNKNOWN_RESOURCE);
        assertThatThrownBy(() -> queues.enqueue(PROBE, FakeCommandSpec.named("after").build(), "after"))
            .isInstanceOfSatisfying(CommandRejectedException.class,
                refused -> assertThat(refused.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));
    }
}
