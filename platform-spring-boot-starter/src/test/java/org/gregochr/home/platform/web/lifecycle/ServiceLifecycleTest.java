package org.gregochr.home.platform.web.lifecycle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import java.time.Duration;

import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.RampRunner;
import org.gregochr.home.platform.web.endpoint.CommandResponses;
import org.gregochr.home.platform.web.sse.SseSessions;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** The order of a service's start and stop, and that every step of stopping runs even when one fails. */
@Tag("spring")
class ServiceLifecycleTest {

    private static final Duration DRAIN = Duration.ofSeconds(3);

    private final CommandQueues queues = mock(CommandQueues.class);
    private final CommandResponses responses = mock(CommandResponses.class);
    private final SseSessions sessions = mock(SseSessions.class);
    private final WatchdogLifecycle watchdog = mock(WatchdogLifecycle.class);
    private final ServiceLifecycle lifecycle = new ServiceLifecycle(queues, responses, sessions, watchdog, DRAIN);

    @Test
    void startingStartsTheQueuesOnce() {
        lifecycle.start();
        lifecycle.start();
        assertThat(lifecycle.isRunning()).isTrue();
        verify(queues, times(1)).start();
    }

    @Test
    void stoppingRefusesNewStreamsThenStopsTheWatchdogThenDrainsThenAnswersWaitsThenClosesStreams() {
        lifecycle.start();
        lifecycle.stop();
        InOrder order = inOrder(watchdog, queues, responses, sessions);
        order.verify(sessions).beginClosing();
        order.verify(watchdog).stop();
        order.verify(queues).shutdown(DRAIN);
        order.verify(responses).completeAll();
        order.verify(sessions).closeAll(Duration.ofSeconds(1));
        assertThat(lifecycle.isRunning()).isFalse();
    }

    @Test
    void stoppingAServiceThatNeverStartedDoesNothing() {
        lifecycle.stop();
        verifyNoInteractions(watchdog, queues, responses, sessions);
    }

    @Test
    void stoppingTwiceStopsOnce() {
        lifecycle.start();
        lifecycle.stop();
        lifecycle.stop();
        verify(queues, times(1)).shutdown(DRAIN);
    }

    @Test
    void waitsAndStreamsAreStillClosedWhenTheDrainFails() {
        doThrow(new IllegalStateException("drain")).when(queues).shutdown(DRAIN);
        lifecycle.start();
        assertThatThrownBy(lifecycle::stop).isInstanceOf(IllegalStateException.class).hasMessage("drain");
        verify(responses).completeAll();
        verify(sessions).closeAll(Duration.ofSeconds(1));
    }

    @Test
    void streamsAreStillClosedWhenAnsweringWaitsFails() {
        doThrow(new IllegalStateException("waits")).when(responses).completeAll();
        lifecycle.start();
        assertThatThrownBy(lifecycle::stop).isInstanceOf(IllegalStateException.class).hasMessage("waits");
        verify(sessions).closeAll(Duration.ofSeconds(1));
    }

    @Test
    void theQueuesAreNotDrainedWhenTheWatchdogCannotStop() {
        doThrow(new IllegalStateException("watchdog")).when(watchdog).stop();
        lifecycle.start();
        assertThatThrownBy(lifecycle::stop).isInstanceOf(IllegalStateException.class);
        verify(queues).start();
        verifyNoMoreInteractions(queues);
        verify(responses).completeAll();
    }

    @Test
    void itRunsInTheLastPhase() {
        assertThat(lifecycle.getPhase()).isEqualTo(Integer.MAX_VALUE);
    }

    @Test
    void theRampRunnerIsStoppedRightAfterTheWatchdogAndBeforeTheQueuesDrain() {
        RampRunner runner = mock(RampRunner.class);
        ServiceLifecycle withRamps = new ServiceLifecycle(queues, responses, sessions, watchdog, DRAIN, runner);

        withRamps.start();
        withRamps.stop();

        InOrder order = inOrder(watchdog, runner, queues, responses);
        order.verify(watchdog).stop();
        order.verify(runner).stop();
        order.verify(queues).shutdown(DRAIN);
        order.verify(responses).completeAll();
    }

    @Test
    void aRunnerThatFailsToStopDoesNotKeepTheQueuesFromShuttingDown() {
        RampRunner runner = mock(RampRunner.class);
        doThrow(new IllegalStateException("runner")).when(runner).stop();
        ServiceLifecycle withRamps = new ServiceLifecycle(queues, responses, sessions, watchdog, DRAIN, runner);

        withRamps.start();
        withRamps.stop();

        verify(queues).shutdown(DRAIN);
        verify(responses).completeAll();
    }
}
