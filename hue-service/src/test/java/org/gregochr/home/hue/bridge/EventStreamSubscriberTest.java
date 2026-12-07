package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Flow;

import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.junit.jupiter.api.Test;

/** The body subscriber: parsing as chunks arrive, one chunk requested at a time, overflow, cancel and the ends. */
class EventStreamSubscriberTest {

    private static final String EVENT_A = "[{\"type\":\"update\",\"data\":[{\"id\":\"a\",\"type\":\"light\"}]}]";
    private static final String EVENT_B = "[{\"type\":\"update\",\"data\":[{\"id\":\"b\",\"type\":\"light\"}]}]";

    /** A subscription that counts what the subscriber asks of it. */
    private static final class CountingSubscription implements Flow.Subscription {
        private final List<Long> requests = new ArrayList<>();
        private int cancels;

        @Override
        public void request(long n) {
            requests.add(n);
        }

        @Override
        public void cancel() {
            cancels++;
        }
    }

    private final ManualClock clock = new ManualClock();
    private final EventBuffer buffer = new EventBuffer(2, new AdvancingWaiter(clock), clock);
    private final CountingSubscription subscription = new CountingSubscription();

    private EventStreamSubscriber subscriber(long cap) {
        return new EventStreamSubscriber(buffer, cap);
    }

    private static List<ByteBuffer> chunk(String text) {
        return List.of(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
    }

    private static String frame(String json) {
        return "data: " + json + "\n\n";
    }

    private List<String> bufferedIds() {
        return buffer.drain().events().stream().map(event -> event.data().path("id").asString()).toList();
    }

    @Test
    void itAsksForOneChunkAtTheStartAndOneMoreAfterEachChunk() {
        EventStreamSubscriber subscriber = subscriber(10_000);

        subscriber.onSubscribe(subscription);
        subscriber.onNext(chunk(": hi\n\n"));
        subscriber.onNext(chunk(frame(EVENT_A)));

        assertThat(subscription.requests).containsExactly(1L, 1L, 1L);
        assertThat(subscription.cancels).isZero();
        assertThat(bufferedIds()).containsExactly("a");
    }

    @Test
    void anEventSplitOverTwoChunksIsBufferedOnceWhole() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        String text = frame(EVENT_A);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(chunk(text.substring(0, 20)));
        assertThat(bufferedIds()).isEmpty();
        subscriber.onNext(chunk(text.substring(20)));

        assertThat(bufferedIds()).containsExactly("a");
    }

    @Test
    void severalBuffersInOneDeliveryAreAllRead() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(List.of(ByteBuffer.wrap(frame(EVENT_A).getBytes(StandardCharsets.UTF_8)),
            ByteBuffer.wrap(frame(EVENT_B).getBytes(StandardCharsets.UTF_8))));

        assertThat(bufferedIds()).containsExactly("a", "b");
    }

    @Test
    void anEventThatOverflowsTheBufferCancelsTheSubscriptionAndAsksForNoMore() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);
        subscriber.onNext(chunk(frame(EVENT_A)));
        subscriber.onNext(chunk(frame(EVENT_B)));
        assertThat(subscription.cancels).isZero();

        subscriber.onNext(chunk(frame(EVENT_A)));

        assertThat(buffer.overflowed()).isTrue();
        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).containsExactly(1L, 1L, 1L);
    }

    @Test
    void cancelCancelsTheSubscription() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);

        subscriber.cancel();

        assertThat(subscription.cancels).isEqualTo(1);
    }

    @Test
    void afterACancelNoMoreChunksAreRequested() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);
        subscriber.cancel();

        subscriber.onNext(chunk(frame(EVENT_A)));

        assertThat(subscription.requests).containsExactly(1L);
    }

    @Test
    void aCancelBeforeTheSubscriptionArrivesCancelsItAtOnceAndRequestsNothing() {
        EventStreamSubscriber subscriber = subscriber(10_000);

        subscriber.cancel();
        subscriber.onSubscribe(subscription);

        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).isEmpty();
    }

    @Test
    void aFailureEndsTheBufferWithItsCause() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        IOException failure = new IOException("gone");

        subscriber.onError(failure);

        EventBuffer.Drained drained = buffer.drain();
        assertThat(drained.ended()).isTrue();
        assertThat(drained.cause()).isSameAs(failure);
    }

    @Test
    void aCompletionEndsTheBufferCleanly() {
        EventStreamSubscriber subscriber = subscriber(10_000);

        subscriber.onComplete();

        EventBuffer.Drained drained = buffer.drain();
        assertThat(drained.ended()).isTrue();
        assertThat(drained.cause()).isNull();
    }

    @Test
    void theBodyIsCompleteAtOnceSoTheResponseCompletesWithTheHeaders() {
        assertThat(subscriber(10_000).getBody().toCompletableFuture()).isCompleted();
    }

    @Test
    void aMalformedPayloadIsLoggedBySizeOnlyAndTheNextEventStillApplies() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);
        try (LogCapture log = LogCapture.of(EventStreamSubscriber.class)) {
            subscriber.onNext(chunk(frame("{broken secret-looking text")));
            subscriber.onNext(chunk(frame(EVENT_A)));

            assertThat(log.everything()).hasSize(1).first().asString().contains("malformed")
                .contains("27 bytes").doesNotContain("secret").doesNotContain("broken");
        }
        assertThat(bufferedIds()).containsExactly("a");
    }

    @Test
    void anEventOverTheSizeCapIsLoggedBySizeOnlyAndSkipped() {
        EventStreamSubscriber subscriber = subscriber(30);
        subscriber.onSubscribe(subscription);
        try (LogCapture log = LogCapture.of(EventStreamSubscriber.class)) {
            subscriber.onNext(chunk(frame(EVENT_A)));

            assertThat(log.everything()).hasSize(1).first().asString().contains("over the size limit")
                .doesNotContain("\"id\"");
        }
        assertThat(bufferedIds()).isEmpty();
    }

    @Test
    void aFailureInsideOnNextCancelsTheSubscriptionAndEndsTheBufferWithTheCause() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(java.util.Collections.singletonList(null));

        EventBuffer.Drained drained = buffer.drain();
        assertThat(drained.ended()).isTrue();
        assertThat(drained.cause()).isInstanceOf(NullPointerException.class);
        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).as("it asks for nothing more").containsExactly(1L);
    }

    @Test
    void anErrorInsideOnNextIsHandledTheSameWay() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);
        List<ByteBuffer> broken = new ArrayList<>() {
            @Override
            public void forEach(java.util.function.Consumer<? super ByteBuffer> action) {
                throw new StackOverflowError();
            }
        };

        subscriber.onNext(broken);

        EventBuffer.Drained drained = buffer.drain();
        assertThat(drained.ended()).isTrue();
        assertThat(drained.cause()).isInstanceOf(StackOverflowError.class);
        assertThat(subscription.cancels).isEqualTo(1);
    }

    @Test
    void aPayloadWithNoResourcesBuffersNothing() {
        EventStreamSubscriber subscriber = subscriber(10_000);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(chunk(frame("[]")));

        assertThat(bufferedIds()).isEmpty();
        assertThat(buffer.overflowed()).isFalse();
    }
}
