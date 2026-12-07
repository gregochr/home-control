package org.gregochr.home.hue.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doAnswer;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.hue.command.AllOffSpec;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * On shutdown the monitor stops <strong>before</strong> the command queues drain: it only feeds state, and a queue
 * that is draining may still run commands that the monitor's late reports would otherwise confuse.
 */
@Tag("spring")
class ShutdownOrderTest {

    /** What a command saw when it was enqueued from inside {@code monitor.close()}. */
    private static final List<ProblemType> SEEN_BY_THE_MONITOR = new CopyOnWriteArrayList<>();

    /** A monitor that, as it is closed, tries to enqueue a command and notes why that was refused. */
    @TestConfiguration(proxyBeanMethods = false)
    static class RecordingMonitor {

        @Bean(destroyMethod = "")
        @Primary
        BridgeMonitor recordingMonitor(ObjectProvider<CommandQueues> queues) {
            BridgeMonitor monitor = Mockito.mock(BridgeMonitor.class);
            doAnswer(invocation -> {
                try {
                    queues.getObject().enqueue(HueKinds.HOME, new AllOffSpec(null), "monitor");
                } catch (CommandRejectedException refused) {
                    SEEN_BY_THE_MONITOR.add(refused.problem().type());
                }
                return null;
            }).when(monitor).close();
            return monitor;
        }
    }

    @Test
    void theMonitorIsClosedWhileTheQueuesStillAcceptCommands() {
        SEEN_BY_THE_MONITOR.clear();
        ConfigurableApplicationContext context = AppRunner.builder(RecordingMonitor.class, StubBeans.keyFile()).run();
        CommandQueues queues = context.getBean(CommandQueues.class);

        context.close();

        assertThat(SEEN_BY_THE_MONITOR).as("the monitor was closed, and the queues were still accepting")
            .isNotEmpty().containsOnly(ProblemType.DEVICE_OFFLINE);
        assertThatThrownBy(() -> queues.enqueue(HueKinds.HOME, new AllOffSpec(null), "after"))
            .isInstanceOfSatisfying(CommandRejectedException.class,
                refused -> assertThat(refused.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));
    }
}
