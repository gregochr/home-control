package org.gregochr.home.admin.client;

import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Puts a relay whose exchange with sonos-service is scripted in place of the app's own, for a Spring test of what the
 * app does with each outcome, with no socket to a service. It lives in this package because the seam is
 * package-private.
 */
@TestConfiguration(proxyBeanMethods = false)
public class ScriptedArtRelay {

    /** What the scripted exchange does, and what it saw. */
    public static final class Exchanges {
        private final AtomicInteger arrived = new AtomicInteger();
        private volatile CountDownLatch released = new CountDownLatch(1);
        private volatile Mode mode = Mode.ANSWER;
        private volatile Exchange answer = new Exchange.TimedOut();
        private volatile RuntimeException failure = new IllegalStateException("not scripted");

        private enum Mode { ANSWER, THROW, HOLD }

        Exchange send(HttpRequest.Builder request, Duration deadline) throws InterruptedException {
            arrived.incrementAndGet();
            CountDownLatch gate = released;
            return switch (mode) {
                case ANSWER -> answer;
                case THROW -> throw failure;
                case HOLD -> {
                    if (!gate.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
                        throw new AssertionError("a held call was never released");
                    }
                    yield answer;
                }
            };
        }

        /**
         * Answers every call with this outcome.
         *
         * @param outcome what the exchange came to
         */
        public void answerWith(Exchange outcome) {
            answer = outcome;
            mode = Mode.ANSWER;
        }

        /**
         * Answers every call with an image the relay accepts.
         *
         * @param jpeg the bytes of a JPEG
         * @param etag the {@code ETag} to send
         */
        public void answerWithJpeg(byte[] jpeg, String etag) {
            answerWith(new Exchange.Answered(200, HttpHeaders.of(Map.of("Content-Type", List.of("image/jpeg"),
                "ETag", List.of(etag)), (name, value) -> true), jpeg));
        }

        /**
         * Throws this from every call.
         *
         * @param thrown what the exchange throws
         */
        public void throwing(RuntimeException thrown) {
            failure = thrown;
            mode = Mode.THROW;
        }

        /** Holds every call until {@link #release()}. */
        public void hold() {
            released = new CountDownLatch(1);
            mode = Mode.HOLD;
        }

        /** Lets every held call go, with the outcome last given to {@link #answerWith}. */
        public void release() {
            released.countDown();
        }

        /**
         * Waits until this many calls have been made.
         *
         * @param count how many
         */
        public void awaitCalls(int count) {
            Eventually.await(count + " calls to the exchange", () -> arrived.get() >= count);
        }

        /**
         * Gives how many calls have been made.
         *
         * @return the number of calls
         */
        public int calls() {
            return arrived.get();
        }

        /** Forgets the calls and the script, so that a test starts from nothing. */
        public void reset() {
            released.countDown();
            arrived.set(0);
            answer = new Exchange.TimedOut();
            mode = Mode.ANSWER;
        }
    }

    /**
     * Gives the script.
     *
     * @return the exchange the relay sends through
     */
    @Bean
    public Exchanges exchanges() {
        return new Exchanges();
    }

    /**
     * Gives the relay, which wins over the app's: a short slot wait, so a busy relay is refused at once, and a ticker
     * that only a test moves.
     *
     * @param exchanges the script
     * @param ticker the clock of the memory of timeouts
     * @return the relay
     */
    @Bean
    @Primary
    public ArtRelay scriptedArtRelay(Exchanges exchanges, ManualTicker ticker) {
        return new ArtRelay(URI.create("http://127.0.0.1:1"), exchanges::send, ArtRelay.DEADLINE,
            Duration.ofMillis(50), ticker, ArtRelay.MEMORY_MAX);
    }

    /**
     * Gives the clock the memory of timeouts is measured on.
     *
     * @return a ticker that stands still
     */
    @Bean
    public ManualTicker manualTicker() {
        return new ManualTicker();
    }
}
