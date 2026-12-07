package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

class CappedBodySubscriberTest {

    private static final class RecordingSubscription implements Flow.Subscription {
        private final AtomicLong requested = new AtomicLong();
        private final AtomicBoolean cancelled = new AtomicBoolean();

        @Override
        public void request(long n) {
            requested.addAndGet(n);
        }

        @Override
        public void cancel() {
            cancelled.set(true);
        }
    }

    private static List<ByteBuffer> buffers(String... parts) {
        return java.util.Arrays.stream(parts).map(part -> ByteBuffer.wrap(part.getBytes(StandardCharsets.UTF_8)))
            .toList();
    }

    @Test
    void itAsksForEverythingAndCollectsTheBody() throws Exception {
        CappedBodySubscriber subscriber = new CappedBodySubscriber(10, 200);
        RecordingSubscription subscription = new RecordingSubscription();

        subscriber.onSubscribe(subscription);
        subscriber.onNext(buffers("abc", "de"));
        subscriber.onNext(buffers("f"));
        subscriber.onComplete();

        assertThat(subscription.requested.get()).isEqualTo(Long.MAX_VALUE);
        assertThat(subscriber.getBody().toCompletableFuture().get())
            .isEqualTo("abcdef".getBytes(StandardCharsets.UTF_8));
        assertThat(subscription.cancelled).isFalse();
    }

    @Test
    void aBodyExactlyAtTheCapIsKept() throws Exception {
        CappedBodySubscriber subscriber = new CappedBodySubscriber(5, 200);
        subscriber.onSubscribe(new RecordingSubscription());

        subscriber.onNext(buffers("12345"));
        subscriber.onComplete();

        assertThat(subscriber.getBody().toCompletableFuture().get()).hasSize(5);
    }

    @Test
    void aBodyOneByteOverTheCapCancelsTheSubscriptionAndFails() {
        CappedBodySubscriber subscriber = new CappedBodySubscriber(5, 207);
        RecordingSubscription subscription = new RecordingSubscription();
        subscriber.onSubscribe(subscription);

        subscriber.onNext(buffers("1234", "56"));

        assertThat(subscription.cancelled).isTrue();
        assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get())
            .isInstanceOf(ExecutionException.class).hasCauseInstanceOf(BodyTooLargeException.class)
            .cause().satisfies(cause -> {
                assertThat(((BodyTooLargeException) cause).status()).isEqualTo(207);
                assertThat(((BodyTooLargeException) cause).limit()).isEqualTo(5);
            });
    }

    @Test
    void theCapCountsAcrossChunks() {
        CappedBodySubscriber subscriber = new CappedBodySubscriber(5, 200);
        RecordingSubscription subscription = new RecordingSubscription();
        subscriber.onSubscribe(subscription);

        subscriber.onNext(buffers("123"));
        subscriber.onNext(buffers("456"));

        assertThat(subscription.cancelled).isTrue();
    }

    @Test
    void nothingIsCollectedAfterTheBodyHasFailed() {
        CappedBodySubscriber subscriber = new CappedBodySubscriber(2, 200);
        subscriber.onSubscribe(new RecordingSubscription());
        subscriber.onNext(buffers("abc"));

        subscriber.onNext(buffers("d"));
        subscriber.onComplete();

        assertThat(subscriber.getBody().toCompletableFuture()).isCompletedExceptionally();
    }

    @Test
    void anErrorFailsTheBody() {
        CappedBodySubscriber subscriber = new CappedBodySubscriber(5, 200);
        subscriber.onSubscribe(new RecordingSubscription());

        subscriber.onError(new IOException("broken"));

        assertThatThrownBy(() -> subscriber.getBody().toCompletableFuture().get())
            .hasRootCauseMessage("broken");
    }
}
