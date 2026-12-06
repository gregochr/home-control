package org.gregochr.home.platform.web.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.Subscriber;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Closing every open stream at shutdown, whatever state they are in. */
@Tag("spring")
class SseSessionsTest {

    private final SseSessions sessions = new SseSessions();
    private final EventCodec codec = EventCodec.withDefaultMapper();

    @Test
    void sessionsAreCountedWhileOpenAndForgottenWhenClosed() {
        SseSession first = sessions.open(codec, () -> { });
        sessions.open(codec, () -> { });
        assertThat(sessions.count()).isEqualTo(2);
        first.close();
        assertThat(sessions.count()).isEqualTo(1);
    }

    @Test
    void anOpenThatLosesTheRaceWithShutdownIsRefusedWithoutRegisteringAndReleasesItsSlot() {
        AtomicInteger released = new AtomicInteger();
        // A request passes the controller's early check, then is held while shutdown runs to completion.
        assertThat(sessions.closing()).isFalse();
        sessions.beginClosing();
        sessions.closeAll(Duration.ofSeconds(1));

        assertThatThrownBy(() -> sessions.open(codec, released::incrementAndGet))
            .isInstanceOfSatisfying(CommandRejectedException.class,
                refused -> assertThat(refused.problem().type()).isEqualTo(ProblemType.SHUTTING_DOWN));

        assertThat(released).hasValue(1);
        assertThat(sessions.count()).isZero();
    }

    @Test
    void aStreamOpenedBeforeShutdownBeganIsClosedByCloseAll() {
        Subscriber subscriber = mock(Subscriber.class);
        SseSession session = sessions.open(codec, () -> { });
        session.bind(subscriber);
        assertThat(sessions.count()).isEqualTo(1);
        sessions.beginClosing();
        sessions.closeAll(Duration.ofMillis(20));
        verify(subscriber).close();
    }

    @Test
    void aStreamWithoutASubscriberOpenedBeforeShutdownBeganIsEndedByCloseAll() {
        sessions.open(codec, () -> { });
        sessions.beginClosing();
        sessions.closeAll(Duration.ofSeconds(1));
        assertThat(sessions.count()).isZero();
    }

    @Test
    void closingAllEndsEverySessionThatHasNoSubscriber() {
        sessions.open(codec, () -> { });
        sessions.open(codec, () -> { });
        sessions.closeAll(Duration.ofSeconds(1));
        assertThat(sessions.count()).isZero();
    }

    @Test
    void aStreamThatDoesNotCloseInTimeIsLeftAndTheRestAreStillClosed() {
        SseSession stuck = sessions.open(codec, () -> { });
        Subscriber subscriber = mock(Subscriber.class);
        stuck.bind(subscriber);
        sessions.open(codec, () -> { });
        sessions.closeAll(Duration.ofMillis(20));
        verify(subscriber).close();
        assertThat(sessions.count()).isEqualTo(1);
    }

    @Test
    void aFailureWhileClosingIsContainedAndNeverThrown() {
        SseSession broken = sessions.open(codec, () -> { });
        Subscriber subscriber = mock(Subscriber.class);
        doThrow(new IllegalStateException("boom")).when(subscriber).close();
        broken.bind(subscriber);
        sessions.closeAll(Duration.ofMillis(20));
        assertThat(sessions.count()).isEqualTo(1);
    }

    @Test
    void anInterruptedShutdownKeepsTheInterruptFlag() {
        sessions.open(codec, () -> { });
        Thread.currentThread().interrupt();
        try {
            sessions.closeAll(Duration.ofSeconds(1));
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }
}
