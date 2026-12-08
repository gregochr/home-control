package org.gregochr.home.platform.core.sse;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Flow;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;

/** The shared body subscriber: one chunk at a time, parsing, cancel, the stop hook, failures and the ends. */
class SseBodySubscriberTest {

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

    /** A handler that records everything, and can be told to stop reading or to throw from an event. */
    private static final class RecordingHandler implements SseBodySubscriber.Handler {
        private final List<String> events = new ArrayList<>();
        private final List<String> comments = new ArrayList<>();
        private final List<Long> tooLarge = new ArrayList<>();
        private final List<Throwable> failures = new ArrayList<>();
        private int completions;
        private boolean go = true;
        private RuntimeException throwFromEvent;

        @Override
        public void event(String id, String data) {
            if (throwFromEvent != null) {
                throw throwFromEvent;
            }
            events.add(id + "|" + data);
        }

        @Override
        public void tooLarge(long bytes) {
            tooLarge.add(bytes);
        }

        @Override
        public void comment(String text) {
            comments.add(text);
        }

        @Override
        public void onFailure(Throwable failure) {
            failures.add(failure);
        }

        @Override
        public void onComplete() {
            completions++;
        }

        @Override
        public boolean shouldContinue() {
            return go;
        }
    }

    private final RecordingHandler handler = new RecordingHandler();
    private final CountingSubscription subscription = new CountingSubscription();

    private SseBodySubscriber subscriber(long cap) {
        return new SseBodySubscriber(cap, handler);
    }

    private static List<ByteBuffer> chunk(String text) {
        return List.of(ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void itAsksForOneChunkAtTheStartAndOneMoreAfterEachChunk() {
        SseBodySubscriber subscriber = subscriber(1_000);

        subscriber.onSubscribe(subscription);
        subscriber.onNext(chunk(": hi\n\n"));
        subscriber.onNext(chunk("id: 1\ndata: a\n\n"));

        assertThat(subscription.requests).containsExactly(1L, 1L, 1L);
        assertThat(subscription.cancels).isZero();
        assertThat(handler.comments).containsExactly(" hi");
        assertThat(handler.events).containsExactly("1|a");
    }

    @Test
    void severalBuffersInOneDeliveryAreAllRead() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(List.of(ByteBuffer.wrap("data: a\n\n".getBytes(StandardCharsets.UTF_8)),
            ByteBuffer.wrap("data: b\n\n".getBytes(StandardCharsets.UTF_8))));

        assertThat(handler.events).containsExactly("null|a", "null|b");
    }

    @Test
    void anOversizeEventIsReportedToTheHandler() {
        SseBodySubscriber subscriber = subscriber(5);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(chunk("data: abcdef\n\n"));

        assertThat(handler.tooLarge).containsExactly(12L);
    }

    @Test
    void whenTheHandlerSaysStopItCancelsAndAsksForNoMore() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);
        handler.go = false;

        subscriber.onNext(chunk("data: a\n\n"));

        assertThat(handler.events).containsExactly("null|a");
        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).containsExactly(1L);
        assertThat(handler.failures).isEmpty();
    }

    @Test
    void cancelCancelsTheSubscription() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);

        subscriber.cancel();

        assertThat(subscription.cancels).isEqualTo(1);
    }

    @Test
    void afterACancelNoMoreChunksAreRequested() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);
        subscriber.cancel();

        subscriber.onNext(chunk("data: a\n\n"));

        assertThat(subscription.requests).containsExactly(1L);
    }

    @Test
    void aCancelBeforeTheSubscriptionArrivesCancelsItAtOnceAndRequestsNothing() {
        SseBodySubscriber subscriber = subscriber(1_000);

        subscriber.cancel();
        subscriber.onSubscribe(subscription);

        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).isEmpty();
    }

    @Test
    void aCancelCanBeRepeatedSafely() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.cancel();
        subscriber.cancel();
        subscriber.onSubscribe(subscription);
        subscriber.cancel();
        subscriber.cancel();

        assertThat(subscription.cancels).isEqualTo(3);
    }

    @Test
    void aFailureFromTheBodyIsPassedOnAsIs() {
        SseBodySubscriber subscriber = subscriber(1_000);
        IOException failure = new IOException("gone");

        subscriber.onError(failure);

        assertThat(handler.failures).containsExactly(failure);
        assertThat(handler.completions).isZero();
    }

    @Test
    void aCompletionIsPassedOn() {
        SseBodySubscriber subscriber = subscriber(1_000);

        subscriber.onComplete();

        assertThat(handler.completions).isEqualTo(1);
        assertThat(handler.failures).isEmpty();
    }

    @Test
    void theBodyIsCompleteAtOnceSoTheResponseCompletesWithTheHeaders() {
        assertThat(subscriber(1_000).getBody().toCompletableFuture()).isCompleted();
    }

    @Test
    void aFailureInTheParserCancelsTheSubscriptionAndIsReportedOnce() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(Collections.singletonList(null));

        assertThat(handler.failures).hasSize(1).first().isInstanceOf(NullPointerException.class);
        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).as("it asks for nothing more").containsExactly(1L);
    }

    @Test
    void aFailureInTheHandlerIsHandledTheSameWay() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);
        IllegalStateException boom = new IllegalStateException("boom");
        handler.throwFromEvent = boom;

        subscriber.onNext(chunk("data: a\n\n"));

        assertThat(handler.failures).containsExactly(boom);
        assertThat(subscription.cancels).isEqualTo(1);
        assertThat(subscription.requests).containsExactly(1L);
    }

    @Test
    void anErrorThrownInsideOnNextIsHandledTheSameWay() {
        SseBodySubscriber subscriber = subscriber(1_000);
        subscriber.onSubscribe(subscription);
        List<ByteBuffer> broken = new ArrayList<>() {
            @Override
            public void forEach(Consumer<? super ByteBuffer> action) {
                throw new StackOverflowError();
            }
        };

        subscriber.onNext(broken);

        assertThat(handler.failures).hasSize(1).first().isInstanceOf(StackOverflowError.class);
        assertThat(subscription.cancels).isEqualTo(1);
    }

    @Test
    void aHandlerThatDoesNotOverrideShouldContinueReadsOn() {
        SseBodySubscriber.Handler plain = new SseBodySubscriber.Handler() {
            @Override
            public void event(String id, String data) {
                handler.events.add(data);
            }

            @Override
            public void tooLarge(long bytes) {
                handler.tooLarge.add(bytes);
            }

            @Override
            public void onFailure(Throwable failure) {
                handler.failures.add(failure);
            }

            @Override
            public void onComplete() {
                handler.completions++;
            }
        };
        SseBodySubscriber subscriber = new SseBodySubscriber(1_000, plain);
        subscriber.onSubscribe(subscription);

        subscriber.onNext(chunk(": beat\ndata: a\n\n"));

        assertThat(plain.shouldContinue()).isTrue();
        assertThat(handler.events).containsExactly("a");
        assertThat(subscription.requests).containsExactly(1L, 1L);
    }
}
