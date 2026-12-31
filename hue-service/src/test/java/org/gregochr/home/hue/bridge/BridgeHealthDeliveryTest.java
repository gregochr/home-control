package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import org.gregochr.home.hue.bridge.BridgeResult.Ok;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** How {@link BridgeHealth} hands changes to the listener, what close stops, and the stale-stream rule. */
class BridgeHealthDeliveryTest {

    private final RecordingListener listener = new RecordingListener();
    private final BridgeHealth health = new BridgeHealth(listener);
    private final AtomicInteger reconnects = new AtomicInteger();

    private BridgeHealthDeliveryTest online() {
        health.onForcedReconnect(reconnects::incrementAndGet);
        BridgeKit.caughtUp(health);
        return this;
    }

    private static BridgeResult<JsonNode> ok() {
        return new Ok<>(null);
    }

    private static BridgeResult<JsonNode> unreachable(Reason reason) {
        return new Unreachable<>(reason);
    }

    // ---- delivery to the listener ----

    /** A listener that runs a step on each online report, so a test can do what a real listener might. */
    private static BridgeStatusListener onOnline(Runnable step) {
        return new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
                step.run();
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
            }
        };
    }

    @Test
    void aListenerThatCallsRecordFromInsideOnlineDoesNotDeadlockAndTheNestedChangeFollows() {
        AtomicReference<BridgeHealth> self = new AtomicReference<>();
        List<String> seen = new CopyOnWriteArrayList<>();
        BridgeHealth nested = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
                seen.add("online:" + online);
                if (online) {
                    self.get().record(unreachable(Reason.CONNECT_REFUSED));
                    seen.add("returned");
                }
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
            }
        });
        self.set(nested);

        BridgeKit.caughtUp(nested);

        assertThat(seen).as("the nested change is delivered after the callback returns")
            .containsExactly("online:true", "returned", "online:false");
    }

    @Test
    void anotherThreadCanRecordWhileTheListenerIsBusyInsideACallback() throws Exception {
        AtomicReference<BridgeHealth> self = new AtomicReference<>();
        AtomicBoolean otherFinished = new AtomicBoolean();
        BridgeHealth busy = new BridgeHealth(onOnline(() -> {
            Thread other = new Thread(() -> {
                self.get().record(ok());
                otherFinished.set(true);
            });
            other.start();
            try {
                other.join(TestPatience.PATIENCE);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));
        self.set(busy);

        BridgeKit.caughtUp(busy);

        assertThat(otherFinished).as("record needs no lock the delivering thread holds").isTrue();
    }

    @Test
    void theListenerIsGivenHowToAskForALossItHasNotTakenIn() {
        AtomicReference<BooleanSupplier> untold = new AtomicReference<>();
        List<Boolean> asked = new CopyOnWriteArrayList<>();
        BridgeHealth health = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void lossesCountedBy(BooleanSupplier ask) {
                untold.set(ask);
            }

            @Override
            public void streamLost() {
                asked.add(untold.get().getAsBoolean());
            }

            @Override
            public void cacheChanged(CacheView view) {
            }
        });

        health.streamLost();

        assertThat(asked).containsExactly(true);
        assertThat(untold.get().getAsBoolean()).isFalse();
    }

    @Test
    void cacheChangesAreDeliveredInOrderAndTheViewIsReadAtDeliveryTime() throws Exception {
        List<String> log = new CopyOnWriteArrayList<>();
        CountDownLatch inFirst = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean first = new AtomicBoolean(true);
        BridgeHealth ordered = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
                log.add("delivered");
                if (first.getAndSet(false)) {
                    inFirst.countDown();
                    awaitQuietly(release);
                }
            }
        });
        Thread slow = new Thread(() -> ordered.cacheChanged(() -> {
            log.add("read-first");
            return CacheView.empty();
        }));
        slow.start();
        assertThat(inFirst.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();

        ordered.cacheChanged(() -> {
            log.add("read-second");
            return CacheView.empty();
        });
        assertThat(log).as("the second change waits its turn and is not read yet")
            .containsExactly("read-first", "delivered");
        release.countDown();
        slow.join(TestPatience.PATIENCE);

        assertThat(log).containsExactly("read-first", "delivered", "read-second", "delivered");
    }

    private static void awaitQuietly(CountDownLatch latch) {
        try {
            latch.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void aListenerThatThrowsIsLoggedByClassAndDeliveryGoesOn() {
        List<String> seen = new CopyOnWriteArrayList<>();
        BridgeHealth throwing = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
                throw new IllegalStateException("secret detail");
            }

            @Override
            public void tlsFailed(boolean failed) {
                seen.add("tls:" + failed);
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
                seen.add("cache");
            }
        });
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            throwing.record(unreachable(Reason.TLS));
            BridgeKit.caughtUp(throwing);
            throwing.cacheChanged(CacheView::empty);

            assertThat(log.everything()).anyMatch(line -> line.contains("IllegalStateException"))
                .noneMatch(line -> line.contains("secret detail"));
        }

        assertThat(seen).containsExactly("tls:true", "cache", "tls:false", "cache");
    }

    // ---- close ----

    @Test
    void afterCloseNothingReachesTheListenerAndNoReconnectIsForced() {
        online();
        health.close();

        health.record(unreachable(Reason.CONNECT_REFUSED));
        BridgeKit.caughtUp(health);
        health.identityMismatch();
        health.cacheChanged(CacheView::empty);
        health.streamStale(health.generation());

        assertThat(listener.log()).containsExactly("online:true");
        assertThat(reconnects).hasValue(0);
    }

    @Test
    void aForcedReconnectDecidedJustBeforeCloseIsDropped() {
        AtomicReference<BridgeHealth> self = new AtomicReference<>();
        BridgeHealth closing = new BridgeHealth(onOnline(() -> self.get().close()));
        self.set(closing);
        AtomicInteger forced = new AtomicInteger();
        closing.onForcedReconnect(forced::incrementAndGet);
        BridgeKit.caughtUp(closing);

        closing.identityMismatch();

        assertThat(forced).hasValue(0);
    }

    // ---- a stream that is not caught up again ----

    @Test
    void aStreamThatIsNotCaughtUpAgainReportsOfflineAndTheNextCatchUpReportsOnline() {
        online();

        health.streamStale(health.generation());
        BridgeKit.caughtUp(health);

        assertThat(listener.log()).containsExactly("online:true", "online:false", "online:true");
        assertThat(reconnects).as("going stale forces nothing").hasValue(0);
    }

    @Test
    void aStaleTimerThatFiresAfterACatchUpDoesNothing() {
        online();
        long before = health.generation();
        BridgeKit.caughtUp(health);

        health.streamStale(before);

        assertThat(listener.log()).containsExactly("online:true");
    }

    @Test
    void aStaleTimerWhileAlreadyOfflineSaysNothing() {
        health.streamStale(health.generation());

        assertThat(listener.log()).isEmpty();
    }

    @Test
    void everyCatchUpCountsAsAGeneration() {
        long start = health.generation();

        BridgeKit.caughtUp(health);
        BridgeKit.caughtUp(health);

        assertThat(health.generation()).isEqualTo(start + 2);
    }

    @Test
    void theCacheIsLostAsSoonAsTheStreamIsGivenUp() {
        online();

        health.forceReconnect();

        assertThat(listener.stream()).containsExactly("heard", "lost");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void aListenerThatTakesNoNoticeOfTheStreamIsStillToldTheView() {
        List<CacheView> views = new CopyOnWriteArrayList<>();
        CacheView read = CacheView.empty();
        BridgeHealth plain = new BridgeHealth(new BridgeStatusListener() {
            @Override
            public void online(boolean online) {
            }

            @Override
            public void tlsFailed(boolean failed) {
            }

            @Override
            public void keyRejected(boolean rejected) {
            }

            @Override
            public void cacheChanged(CacheView view) {
                views.add(view);
            }
        });

        plain.streamLost();
        BridgeKit.caughtUp(plain, () -> read, plain.connection());

        assertThat(views).containsExactly(read);
    }

    @Test
    void aFailureThatForcesAReconnectSaysTheCacheIsLost() {
        online();

        health.record(unreachable(Reason.CONNECT_REFUSED));

        assertThat(listener.stream()).containsExactly("heard", "lost");
        assertThat(reconnects).hasValue(1);
    }

    @Test
    void nothingOfAReadIsDeliveredOnceClosed() {
        online();
        health.close();

        BridgeKit.caughtUp(health, CacheView::empty, health.connection());

        assertThat(listener.stream()).as("only what was heard before").containsExactly("heard");
    }

    @Test
    void aBridgeFoundStartingWhileTheStreamIsBelievedLiveHasTheStreamSaidLost() {
        BridgeKit.caughtUp(health);
        assertThat(listener.stream()).containsExactly("heard");

        health.record(unreachable(Reason.BOOTING));

        assertThat(listener.stream()).containsExactly("heard", "lost");
    }
}
