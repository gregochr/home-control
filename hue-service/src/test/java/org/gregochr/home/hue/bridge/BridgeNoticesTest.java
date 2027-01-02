package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Test;

/** What the delivery of the bridge's notices does when something goes wrong, or two threads meet in it. */
class BridgeNoticesTest {

    private final List<String> told = new CopyOnWriteArrayList<>();
    /** Run by the listener inside its next calls of {@code streamLost}, one each. */
    private final List<Runnable> atTheLoss = new ArrayList<>();
    private final BridgeStatusListener listener = new BridgeStatusListener() {
        @Override
        public void online(boolean online) {
            told.add("online:" + online);
        }

        @Override
        public void tlsFailed(boolean failed) {
            told.add("tls:" + failed);
        }

        @Override
        public void keyRejected(boolean rejected) {
            told.add("key:" + rejected);
        }

        @Override
        public void streamLost() {
            told.add("lost");
            if (!atTheLoss.isEmpty()) {
                atTheLoss.remove(0).run();
            }
        }

        @Override
        public void cacheChanged(CacheView view) {
            told.add("view");
        }
    };
    private final BridgeNotices notices = new BridgeNotices(listener);

    private static <T> T unreadable() {
        throw new IllegalStateException("secret detail");
    }

    @Test
    void aLossStaysUntoldUntilTheListenerHasTakenItIn() {
        List<Boolean> during = new ArrayList<>();
        atTheLoss.add(() -> during.add(notices.untold()));
        assertThat(notices.untold()).isFalse();

        notices.lost();
        assertThat(notices.untold()).isTrue();
        notices.deliver();

        assertThat(during).containsExactly(true);
        assertThat(notices.untold()).isFalse();
    }

    @Test
    void aViewThatCannotBeReadIsLoggedByClassAndTheLossAndWhatFollowsAreStillTold() {
        try (LogCapture log = LogCapture.of(BridgeHealth.class)) {
            notices.changed(BridgeNoticesTest::unreadable);
            notices.lost();
            notices.tell(listener -> listener.online(false));
            notices.deliver();

            assertThat(log.everything()).anyMatch(line -> line.contains("IllegalStateException"))
                .noneMatch(line -> line.contains("secret detail"));
        }

        assertThat(told).containsExactly("lost", "online:false");
    }

    @Test
    void aListenerThatThrowsAtTheLossIsStillToldTheViewAndIsNotToldTheLossAgain() {
        atTheLoss.add(BridgeNoticesTest::unreadable);
        notices.lost();
        notices.changed(CacheView::empty);

        notices.deliver();
        notices.deliver();

        assertThat(told).containsExactly("lost", "view");
    }

    @Test
    void aListenerThatCallsBackIntoBridgeHealthIsToldOfWhatItRaisedAfterItsCallReturns() {
        BridgeHealth health = new BridgeHealth(listener);
        BridgeKit.caughtUp(health);
        told.clear();
        atTheLoss.add(() -> {
            health.record(new BridgeResult.Unreachable<>(BridgeResult.Reason.CONNECT_REFUSED));
            assertThat(told).as("what it raised waits for this call").containsExactly("lost");
        });

        health.streamLost();

        assertThat(told).containsExactly("lost", "lost", "online:false");
    }

    @Test
    void nothingQueuedOrUntoldReachesTheListenerOnceClosed() {
        notices.changed(CacheView::empty);
        notices.lost();
        notices.close();

        notices.deliver();
        notices.lost();
        notices.deliver();

        assertThat(told).isEmpty();
    }

    @Test
    void nothingQueuedIsReadForAListenerThatIsClosed() {
        List<String> read = new ArrayList<>();
        notices.changed(() -> {
            read.add("view");
            return CacheView.empty();
        });

        notices.close();
        notices.deliver();

        assertThat(read).isEmpty();
    }

    @Test
    void aListenerClosedWhileItIsToldHearsNothingMore() {
        atTheLoss.add(() -> {
            notices.tell(listener -> listener.online(false));
            notices.lost();
            notices.close();
        });
        notices.lost();

        notices.deliver();

        assertThat(told).containsExactly("lost");
    }

    /**
     * The second loss is raised while the thread delivering is inside the last thing it had to tell, and whoever
     * raised it has left again: only that thread's look before it leaves can tell it.
     */
    @Test
    void aLossRaisedAsAnotherThreadFinishesItsDeliveryIsToldByThatThread() throws InterruptedException {
        CountDownLatch telling = new CountDownLatch(1);
        CountDownLatch raised = new CountDownLatch(1);
        atTheLoss.add(() -> {
            telling.countDown();
            try {
                assertThat(raised.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        notices.lost();
        Thread delivering = new Thread(notices::deliver);
        delivering.start();
        assertThat(telling.await(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS)).isTrue();

        notices.lost();
        notices.deliver();
        assertThat(told).as("nothing waits for the listener, and nothing is told beside it").containsExactly("lost");
        raised.countDown();
        delivering.join(TestPatience.NETWORK.toMillis());

        assertThat(delivering.isAlive()).isFalse();
        assertThat(told).containsExactly("lost", "lost");
    }
}
