package org.gregochr.home.admin.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Level;
import org.gregochr.home.admin.client.ArtRelay.Answer;
import org.gregochr.home.admin.testing.LogCapture;
import org.gregochr.home.admin.testing.Pictures;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.http.FailureKind;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The art relay with its exchange with sonos-service scripted: the memory of a timeout (length, bound, key),
 * what an exception does, and the four slots. Nothing here waits on a socket, so nothing depends on a schedule;
 * where a thread must be provably waiting, the test waits for the semaphore's queue to say so.
 */
class ArtRelayScriptedTest {

    private static final String VERSION = "0f1e2d3c4b5a6978";
    private static final String OTHER_VERSION = "fedcba9876543210";
    private static final String ROOM = "/sonos/rooms/lounge";
    private static final String QUERY = "v=" + VERSION;

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final ManualTicker ticker = new ManualTicker();
    private final LogCapture logs = new LogCapture(ArtRelay.class.getName(), Level.DEBUG);

    @AfterEach
    void stop() {
        executor.close();
        logs.close();
    }

    private static <T> T within(CompletableFuture<T> future) {
        return future.orTimeout(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).join();
    }

    private static String tag(String version) {
        return "\"" + version + "\"";
    }

    /** One call to the scripted exchange: the path asked for, which is all a test needs of it. */
    private record Call(String path) {
    }

    /** What a scripted exchange answers and what it saw. */
    private static final class Script {
        private final List<Call> calls = new CopyOnWriteArrayList<>();
        private volatile Exchange next = new Exchange.TimedOut();

        Exchange send(HttpRequest.Builder request, Duration deadline) {
            calls.add(new Call(request.build().uri().getPath()));
            return next;
        }
    }

    private static Exchange.Answered jpegAnswer() {
        return new Exchange.Answered(200, HttpHeaders.of(Map.of("Content-Type", List.of("image/jpeg"), "ETag",
            List.of(tag(VERSION))), (name, value) -> true), Pictures.jpeg());
    }

    private ArtRelay scripted(ArtRelay.Sender sender, int memoryMax) {
        return new ArtRelay(URI.create("http://127.0.0.1:1"), sender, ArtRelay.DEADLINE, ArtRelay.SLOT_WAIT, ticker,
            memoryMax);
    }

    private ArtRelay scripted(Script script) {
        return scripted(script::send, ArtRelay.MEMORY_MAX);
    }

    @Test
    void aTimeoutIsRefusedAndTheSameRequestIsNotMadeAgainForTenSeconds() {
        Script script = new Script();
        ArtRelay relay = scripted(script);

        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());

        assertThat(script.calls).as("the second request made no call").hasSize(1);
    }

    @Test
    void theMemoryOfATimeoutIsForThatPathAloneSoAnotherIdIsTheSameCall() {
        Script script = new Script();
        ArtRelay relay = scripted(script);
        relay.relay(ROOM, QUERY);

        relay.relay(ROOM, "v=" + OTHER_VERSION);
        assertThat(script.calls).as("the call to the service never carries the id, so a changed id is the same call")
            .hasSize(1);
        relay.relay("/sonos/favourites/lounge", QUERY);
        relay.relay("/sonos/rooms/bed1", QUERY);

        assertThat(script.calls).extracting(Call::path).containsExactly("/v1/rooms/lounge/art",
            "/v1/favourites/lounge/art", "/v1/rooms/bed1/art");
    }

    @Test
    void aTimeoutIsRememberedForExactlyTenSeconds() {
        Script script = new Script();
        ArtRelay relay = scripted(script);
        relay.relay(ROOM, QUERY);

        ticker.advance(ArtRelay.TIMEOUT_MEMORY.minusNanos(1));
        relay.relay(ROOM, QUERY);
        assertThat(script.calls).as("one nanosecond short of ten seconds").hasSize(1);

        ticker.advance(Duration.ofNanos(1));
        relay.relay(ROOM, QUERY);
        assertThat(script.calls).as("ten seconds on").hasSize(2);
    }

    @Test
    void aFailureThatIsNotATimeoutIsNotRemembered() {
        Script script = new Script();
        script.next = new Exchange.Failed(FailureKind.CONNECT_REFUSED, new IOException("refused"), false);
        ArtRelay relay = scripted(script);

        relay.relay(ROOM, QUERY);
        relay.relay(ROOM, QUERY);

        assertThat(script.calls).hasSize(2);
        assertThat(relay.memorySize()).isZero();
    }

    @Test
    void theMemoryOfTimeoutsIsBoundedAndDropsWhatHasExpiredToMakeRoom() {
        Script script = new Script();
        ArtRelay relay = scripted(script::send, 2);
        relay.relay("/sonos/rooms/one", QUERY);
        relay.relay("/sonos/rooms/two", QUERY);

        relay.relay("/sonos/rooms/one", QUERY);
        assertThat(script.calls).as("a remembered timeout makes no call").hasSize(2);
        relay.relay("/sonos/rooms/three", QUERY);
        relay.relay("/sonos/rooms/three", QUERY);
        assertThat(script.calls).as("a full memory takes no more, so the request is made each time").hasSize(4);
        assertThat(relay.memorySize()).isEqualTo(2);

        ticker.advance(ArtRelay.TIMEOUT_MEMORY);
        relay.relay("/sonos/rooms/three", QUERY);
        relay.relay("/sonos/rooms/three", QUERY);
        assertThat(script.calls).as("what expired is dropped to make room, so the timeout is remembered")
            .hasSize(5);
        assertThat(relay.memorySize()).isEqualTo(1);
    }

    /**
     * A memory whose size, read for the second time by one chosen thread (the check that decides the put), parks that
     * thread after the answer is known and before the put, until the test lets it go.
     */
    private static final class ParkingMemory extends ConcurrentHashMap<String, Long> {
        private final AtomicInteger reads = new AtomicInteger();
        private final CountDownLatch parked = new CountDownLatch(1);
        private final CountDownLatch go = new CountDownLatch(1);
        private volatile Thread chosen;

        @Override
        public int size() {
            int size = super.size();
            if (Thread.currentThread() == chosen && reads.incrementAndGet() == 2) {
                parked.countDown();
                try {
                    if (!go.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
                        throw new AssertionError("the held relay was never let go");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return size;
        }
    }

    @Test
    void theMemoryNeverHoldsMoreThanItsBoundEvenWhenAThreadIsHeldBetweenTheSizeCheckAndThePut() throws Exception {
        ParkingMemory memory = new ParkingMemory();
        ArtRelay relay = new ArtRelay(URI.create("http://127.0.0.1:1"), new Script()::send, ArtRelay.DEADLINE,
            ArtRelay.SLOT_WAIT, ticker, 1, memory);
        Thread first = Thread.ofPlatform().unstarted(() -> relay.relay("/sonos/rooms/one", QUERY));
        memory.chosen = first;
        first.start();
        assertThat(memory.parked.await(TestPatience.SECONDS, TimeUnit.SECONDS))
            .as("the first relay saw room for one timeout and is held before it records it").isTrue();
        AtomicBoolean secondDone = new AtomicBoolean();
        Thread second = Thread.ofPlatform().start(() -> {
            relay.relay("/sonos/rooms/two", QUERY);
            secondDone.set(true);
        });
        Eventually.await("the second relay to be through or stopped at the lock",
            () -> secondDone.get() || second.getState() == Thread.State.BLOCKED);

        memory.go.countDown();
        first.join(TestPatience.NETWORK);
        second.join(TestPatience.NETWORK);
        assertThat(first.isAlive() || second.isAlive()).as("both relays finished").isFalse();

        assertThat(relay.memorySize()).as("a lock around the check and the put keeps the bound exact").isEqualTo(1);
    }

    @Test
    void anExpiredTimeoutIsDroppedOnlyWhenTheMemoryIsFull() {
        Script script = new Script();
        ArtRelay relay = scripted(script::send, 3);
        relay.relay("/sonos/rooms/one", QUERY);
        ticker.advance(ArtRelay.TIMEOUT_MEMORY);

        relay.relay("/sonos/rooms/two", QUERY);

        assertThat(relay.memorySize()).as("not full, so nothing is purged to make room").isEqualTo(2);
    }

    @Test
    void aSecondTimeoutOfARequestInFlightRenewsItsExpiryEvenWhenTheMemoryIsFull() {
        Script script = new Script();
        AtomicReference<ArtRelay> relayRef = new AtomicReference<>();
        AtomicBoolean inner = new AtomicBoolean();
        ArtRelay relay = scripted((request, deadline) -> {
            script.calls.add(new Call(request.build().uri().getPath()));
            if (inner.compareAndSet(false, true)) {
                // While the outer fetch is in flight, the same request is made again, times out and is remembered;
                // then time moves on, and the outer one times out last.
                relayRef.get().relay(ROOM, QUERY);
                ticker.advance(Duration.ofSeconds(5));
            }
            return new Exchange.TimedOut();
        }, 1);
        relayRef.set(relay);

        relay.relay(ROOM, QUERY);
        ticker.advance(Duration.ofSeconds(6));
        relay.relay(ROOM, QUERY);

        assertThat(script.calls).as("the later timeout renewed the memory to 15 s, so eleven seconds on it holds")
            .hasSize(2);
    }

    @Test
    void theMemoryNeverHoldsMoreThanItsBoundWhateverTheRelaysDoAtOnce() {
        Script script = new Script();
        int bound = 3;
        ArtRelay relay = scripted(script::send, bound);
        List<CompletableFuture<Answer>> relays = new ArrayList<>();
        for (int n = 0; n < 64; n++) {
            String path = "/sonos/rooms/room_%d".formatted(n);
            relays.add(CompletableFuture.supplyAsync(() -> relay.relay(path, QUERY), executor));
        }
        relays.forEach(CompletableFuture::join);

        assertThat(relay.memorySize()).isEqualTo(bound);
    }

    @Test
    void anExceptionFromTheExchangeIsNotFoundWithAFixedReasonAndTheSlotComesBack() {
        List<RuntimeException> failures = List.of(new IllegalStateException("boom " + VERSION),
            new CancellationException("cancelled /v1/rooms/lounge/art"));
        for (RuntimeException failure : failures) {
            Script script = new Script();
            ArtRelay relay = scripted((request, deadline) -> {
                script.calls.add(new Call(request.build().uri().getPath()));
                throw failure;
            }, ArtRelay.MEMORY_MAX);

            for (int n = 0; n < ArtRelay.SLOTS + 1; n++) {
                assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
            }

            assertThat(script.calls).as("every relay got a slot, so none leaked").hasSize(ArtRelay.SLOTS + 1);
            assertThat(logs.messages()).as("the class of the exception only, never its message or what it holds")
                .containsOnly("Art not relayed: error (" + failure.getClass().getName() + ")")
                .hasSize(ArtRelay.SLOTS + 1);
            assertThat(logs.events()).allSatisfy(event -> {
                assertThat(event.getLevel()).isEqualTo(Level.WARN);
                assertThat(event.getThrowableProxy()).as("no stack").isNull();
                assertThat(event.getFormattedMessage()).doesNotContain(VERSION).doesNotContain("boom")
                    .doesNotContain("/v1/rooms");
            });
            logs.clear();
        }
    }

    @Test
    void anExceptionAnywhereInTheChecksIsNotFoundToo() {
        ArtRelay relay = scripted((request, deadline) -> new Exchange.Answered(200, null, Pictures.jpeg()),
            ArtRelay.MEMORY_MAX);

        assertThat(relay.relay(ROOM, QUERY)).isEqualTo(new Answer.NotFound());
        assertThat(logs.messages()).hasSize(1).first().asString().startsWith("Art not relayed: error (")
            .contains("NullPointerException").doesNotContain(VERSION);
    }

    /** A scripted exchange that holds every call at its own gate until the test lets it go. */
    private static final class Gates {
        private final List<CountDownLatch> arrived = new CopyOnWriteArrayList<>();

        Exchange send(HttpRequest.Builder request, Duration deadline) throws InterruptedException {
            CountDownLatch gate = new CountDownLatch(1);
            arrived.add(gate);
            if (!gate.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("a held call was never released");
            }
            return jpegAnswer();
        }

        void awaitArrivals(int count) {
            Eventually.await(count + " calls to the exchange", () -> arrived.size() >= count);
        }

        void releaseAll() {
            arrived.forEach(CountDownLatch::countDown);
        }
    }

    @Test
    void fourRelaysRunAtOnceAndAFifthIsRefusedAfterTheSlotWaitWithNoCall() {
        Gates gates = new Gates();
        ArtRelay relay = new ArtRelay(URI.create("http://127.0.0.1:1"), gates::send, ArtRelay.DEADLINE,
            Duration.ofMillis(50), ticker, ArtRelay.MEMORY_MAX);
        List<CompletableFuture<Answer>> held = new ArrayList<>();
        for (int n = 0; n < ArtRelay.SLOTS; n++) {
            held.add(CompletableFuture.supplyAsync(() -> relay.relay(ROOM, QUERY), executor));
        }
        gates.awaitArrivals(ArtRelay.SLOTS);

        Answer fifth = relay.relay(ROOM, QUERY);

        assertThat(fifth).isEqualTo(new Answer.NotFound());
        assertThat(gates.arrived).as("the fifth made no call").hasSize(ArtRelay.SLOTS);
        assertThat(logs.messages()).containsExactly("Art not relayed: busy");
        gates.releaseAll();
        held.forEach(future -> assertThat(within(future)).isInstanceOf(Answer.Image.class));
    }

    @Test
    void aFifthRelayWaitsForASlotAndIsServedWhenOneIsFreedDuringTheWait() {
        Gates gates = new Gates();
        ArtRelay relay = new ArtRelay(URI.create("http://127.0.0.1:1"), gates::send, ArtRelay.DEADLINE,
            TestPatience.SOCKET, ticker, ArtRelay.MEMORY_MAX);
        List<CompletableFuture<Answer>> held = new ArrayList<>();
        for (int n = 0; n < ArtRelay.SLOTS; n++) {
            held.add(CompletableFuture.supplyAsync(() -> relay.relay(ROOM, QUERY), executor));
        }
        gates.awaitArrivals(ArtRelay.SLOTS);
        CompletableFuture<Answer> fifth = CompletableFuture.supplyAsync(() -> relay.relay(ROOM, QUERY), executor);
        Eventually.await("the fifth relay to be waiting for a slot", () -> relay.waiting() == 1);
        assertThat(gates.arrived).as("the fifth has not called while it waits").hasSize(ArtRelay.SLOTS);

        gates.arrived.getFirst().countDown();
        gates.awaitArrivals(ArtRelay.SLOTS + 1);
        gates.releaseAll();

        assertThat(within(fifth)).isInstanceOf(Answer.Image.class);
        held.forEach(future -> assertThat(within(future)).isInstanceOf(Answer.Image.class));
        assertThat(relay.waiting()).isZero();
    }

    @Test
    void aRelayInterruptedWhileItWaitsForASlotIsLoggedAsInterruptedAndNotAsBusy() {
        Gates gates = new Gates();
        ArtRelay relay = new ArtRelay(URI.create("http://127.0.0.1:1"), gates::send, ArtRelay.DEADLINE,
            TestPatience.SOCKET, ticker, ArtRelay.MEMORY_MAX);
        List<CompletableFuture<Answer>> held = new ArrayList<>();
        for (int n = 0; n < ArtRelay.SLOTS; n++) {
            held.add(CompletableFuture.supplyAsync(() -> relay.relay(ROOM, QUERY), executor));
        }
        gates.awaitArrivals(ArtRelay.SLOTS);
        CompletableFuture<Answer> waiting = new CompletableFuture<>();
        AtomicBoolean stillInterrupted = new AtomicBoolean();
        Thread thread = Thread.ofVirtual().start(() -> {
            Answer answer = relay.relay(ROOM, QUERY);
            stillInterrupted.set(Thread.currentThread().isInterrupted());
            waiting.complete(answer);
        });
        Eventually.await("the relay to be waiting for a slot", () -> relay.waiting() == 1);

        thread.interrupt();

        assertThat(within(waiting)).isEqualTo(new Answer.NotFound());
        assertThat(stillInterrupted).isTrue();
        assertThat(logs.messages()).containsExactly("Art not relayed: interrupted");
        gates.releaseAll();
        held.forEach(ArtRelayScriptedTest::within);
    }
}
