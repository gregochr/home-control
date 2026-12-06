package org.gregochr.home.platform.web.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.Subscriber;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** One stream's end-of-life rules: either side closing closes the other, and the slot is released once. */
@Tag("spring")
class SseSessionTest {

    private final AtomicInteger released = new AtomicInteger();
    private final List<SseSession> closed = new ArrayList<>();

    private SseSession session() {
        return new SseSession(EventCodec.withDefaultMapper(), released::incrementAndGet, closed::add);
    }

    @Test
    void aClientThatEndsClosesTheSubscriberAndReleasesItsSlot() {
        SseSession session = session();
        Subscriber subscriber = mock(Subscriber.class);
        session.bind(subscriber);
        session.clientEnded();
        verify(subscriber).close();
        assertThat(released).hasValue(1);
    }

    @Test
    void aClientThatEndsBeforeTheSubscriberExistsClosesItWhenItIsBound() {
        SseSession session = session();
        session.clientEnded();
        assertThat(released).hasValue(1);
        Subscriber late = mock(Subscriber.class);
        session.bind(late);
        verify(late).close();
    }

    @Test
    void aSubscriberBoundToAStreamThatIsStillOpenIsLeftAlone() {
        SseSession session = session();
        Subscriber subscriber = mock(Subscriber.class);
        session.bind(subscriber);
        verify(subscriber, never()).close();
    }

    @Test
    void theSlotIsReleasedExactlyOnceHoweverTheStreamEnds() {
        SseSession session = session();
        session.clientEnded();
        session.close();
        session.abandon();
        assertThat(released).hasValue(1);
        assertThat(closed).containsOnly(session);
    }

    @Test
    void abandoningARefusedSessionReleasesItsSlotAndForgetsIt() {
        SseSession session = session();
        session.abandon();
        assertThat(released).hasValue(1);
        assertThat(closed).containsExactly(session);
    }

    @Test
    void shuttingDownASessionWithNoSubscriberClosesItDirectly() throws Exception {
        SseSession session = session();
        assertThat(session.shutdown(Duration.ofSeconds(1))).isTrue();
        assertThat(released).hasValue(1);
        assertThat(closed).containsExactly(session);
    }

    @Test
    void shuttingDownAsksTheSubscriberToCloseAndReportsWhetherTheSinkClosedInTime() throws Exception {
        SseSession session = session();
        Subscriber subscriber = mock(Subscriber.class);
        session.bind(subscriber);
        assertThat(session.shutdown(Duration.ofMillis(20))).isFalse();
        verify(subscriber).close();
        session.close();
        assertThat(session.shutdown(Duration.ofMillis(20))).isTrue();
    }

    @Test
    void theEmitterHasNoTimeoutOfItsOwn() {
        assertThat(session().emitter().getTimeout()).isZero();
    }
}
