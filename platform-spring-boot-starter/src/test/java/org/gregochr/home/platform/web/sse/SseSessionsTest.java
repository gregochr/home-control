package org.gregochr.home.platform.web.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.testing.TestPatience;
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

    /** A time source a test moves, which counts how often the code under test has read it. */
    private static final class CountedTicker implements LongSupplier {
        private final AtomicLong now = new AtomicLong();
        private final AtomicLong reads = new AtomicLong();

        @Override
        public long getAsLong() {
            long sampled = now.get();
            reads.incrementAndGet();
            return sampled;
        }

        void awaitFurtherReads(long more, Thread watched) {
            long target = reads.get() + more;
            await().atMost(TestPatience.READS).until(() -> reads.get() >= target || !watched.isAlive());
        }
    }

    @Test
    void theShutdownBudgetEndsExactlyWhenTheTickerReachesItAndNotOneNanosecondBefore() throws Exception {
        CountedTicker ticker = new CountedTicker();
        SseSessions timed = new SseSessions(ticker);
        Subscriber subscriber = mock(Subscriber.class);
        timed.open(codec, () -> { }).bind(subscriber);
        Duration budget = Duration.ofMillis(50);
        Thread closing = Thread.ofVirtual().start(() -> timed.closeAll(budget));
        ticker.awaitFurtherReads(6, closing);

        ticker.now.set(budget.toNanos() - 1);
        ticker.awaitFurtherReads(6, closing);
        assertThat(closing.isAlive()).as("1 ns before the budget it is still waiting").isTrue();

        ticker.now.set(budget.toNanos());
        closing.join(Duration.ofSeconds(20));

        assertThat(closing.isAlive()).as("at the budget it gives up").isFalse();
        verify(subscriber).close();
        assertThat(timed.count()).isEqualTo(1);
    }

    @Test
    void oneBudgetIsSharedAcrossStreamsSoASecondStuckStreamGetsWhatTheFirstLeftOver() throws Exception {
        CountedTicker ticker = new CountedTicker();
        SseSessions timed = new SseSessions(ticker);
        Subscriber first = mock(Subscriber.class);
        Subscriber second = mock(Subscriber.class);
        timed.open(codec, () -> { }).bind(first);
        timed.open(codec, () -> { }).bind(second);
        Duration budget = Duration.ofMillis(50);
        Thread closing = Thread.ofVirtual().start(() -> timed.closeAll(budget));
        ticker.awaitFurtherReads(6, closing);

        ticker.now.set(budget.toNanos());
        closing.join(Duration.ofSeconds(20));

        assertThat(closing.isAlive()).isFalse();
        verify(first).close();
        verify(second).close();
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
