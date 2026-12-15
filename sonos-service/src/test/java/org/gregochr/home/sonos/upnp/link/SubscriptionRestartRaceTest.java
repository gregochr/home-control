package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.upnp.link.SubHarness.KEY;
import static org.gregochr.home.sonos.upnp.link.SubHarness.PATH;
import static org.gregochr.home.sonos.upnp.link.SubHarness.granted;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A restart (a retry timer, a renewal answered 412, the sweep of an expired lease) decided for one generation of an
 * entry must do nothing once the topology has removed or replaced that entry. The restart is parked at the point it
 * asks where to be called back, which is after it was decided and before it claims the entry, while the topology
 * changes under it.
 */
class SubscriptionRestartRaceTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final long FIRST = 1;

    private SubHarness h;
    private FakeSpeaker moved;
    private final CountDownLatch parked = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);
    private final AtomicBoolean armed = new AtomicBoolean();

    @BeforeEach
    void start() {
        h = new SubHarness(TestTimings.normal(), false);
        moved = FakeSpeaker.start();
        h.beforeCallbackBase = () -> {
            if (armed.compareAndSet(true, false)) {
                parked.countDown();
                try {
                    release.await(TestPatience.SOCKET_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        };
    }

    @AfterEach
    void stop() {
        release.countDown();
        moved.close();
        h.close();
    }

    /** Runs the restart on its own thread, parked where it asks for the callback address. */
    private Thread parkedRestart(Runnable restart) throws InterruptedException {
        armed.set(true);
        Thread thread = Thread.ofVirtual().start(restart);
        assertThat(parked.await(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
        return thread;
    }

    private void finish(Thread restart) throws InterruptedException {
        release.countDown();
        Bounded.join(restart, TestPatience.NETWORK);
    }

    @Test
    void aRetryForAnEntryTheTopologyHasReplacedSendsNothingToTheOldAddressAndLeavesTheReplacement()
        throws InterruptedException {
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, ""));
        moved.always(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.ensure();
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        Thread retry = parkedRestart(() -> h.manager.retry(KEY, FIRST));
        h.manager.ensure(KEY, moved.address(), 2);
        assertThat(moved.requests()).extracting(FakeSpeaker.Recorded::method).containsExactly("SUBSCRIBE");
        finish(retry);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(moved.requests()).hasSize(1);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void aRetryForAnEntryTheTopologyHasRemovedLeavesItRemoved() throws InterruptedException {
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, ""));
        h.ensure();
        Thread retry = parkedRestart(() -> h.manager.retry(KEY, FIRST));
        h.manager.sync(Map.of(), Set.of());
        finish(retry);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(h.manager.inFlight()).isZero();
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aRenewalAnswered412ForAnEntryTheTopologyHasRemovedDoesNotSubscribeAgain() throws InterruptedException {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(412, ""));
        h.ensure();
        Thread renewal = parkedRestart(() -> h.manager.renew(KEY, FIRST));
        h.manager.sync(Map.of(), Set.of());
        finish(renewal);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void aRenewalAnswered412ForAnEntryTheTopologyHasReplacedLeavesTheReplacement() throws InterruptedException {
        h.speaker.once(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(412, ""));
        moved.always(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.ensure();
        Thread renewal = parkedRestart(() -> h.manager.renew(KEY, FIRST));
        h.manager.ensure(KEY, moved.address(), 2);
        finish(renewal);
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
        assertThat(moved.requests()).hasSize(1);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void anExpiredLeaseForAnEntryTheTopologyHasRemovedIsNotSubscribedAgain() throws InterruptedException {
        h.grant(SID, 1800);
        h.ensure();
        h.clock.advance(Duration.ofSeconds(1801));
        Thread sweep = parkedRestart(h.manager::sweep);
        h.manager.sync(Map.of(), Set.of());
        finish(sweep);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(h.manager.activeCount()).isZero();
    }

    @Test
    void anExpiredLeaseForAnEntryTheTopologyHasReplacedLeavesTheReplacement() throws InterruptedException {
        h.grant(SID, 1800);
        moved.always(FakeSpeaker.subscribe(PATH), granted(SID, 1800));
        h.ensure();
        h.clock.advance(Duration.ofSeconds(1801));
        Thread sweep = parkedRestart(h.manager::sweep);
        h.manager.ensure(KEY, moved.address(), 2);
        finish(sweep);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        assertThat(moved.requests()).hasSize(1);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void aRestartWhileEventingIsOffSendsNothing() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, ""));
        h.ensure();
        h.callbackBase = java.util.Optional.empty();
        h.manager.retry(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRestartAfterShutdownSendsNothing() {
        h.speaker.always(FakeSpeaker.subscribe(PATH), new Answer(500, ""));
        h.ensure();
        h.manager.closeAndUnsubscribe();
        h.manager.retry(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
    }

    @Test
    void aRestartForAnEntryThatIsStillSubscribingSendsNoSecondSubscribe() throws InterruptedException {
        CountDownLatch gate = h.speaker.gate();
        h.speaker.always(FakeSpeaker.subscribe(PATH), new FakeSpeaker.Held(gate, granted(SID, 1800)));
        Thread first = Thread.ofVirtual().start(h::ensure);
        org.gregochr.home.platform.core.testing.Eventually.await("the SUBSCRIBE to reach the speaker",
            () -> h.seen("SUBSCRIBE").size() == 1);
        h.manager.retry(KEY, FIRST);
        assertThat(h.seen("SUBSCRIBE")).hasSize(1);
        gate.countDown();
        Bounded.join(first, TestPatience.NETWORK);
        assertThat(h.manager.activeCount()).isEqualTo(1);
    }

    @Test
    void aSilentSubscriptionWhoseLeaseExpiresTellsTheOwnerItsSilenceChanged() {
        h.grant(SID, 1800);
        h.ensure();
        h.manager.checkInitial(KEY, FIRST);
        assertThat(h.manager.anySilent()).isTrue();
        int before = h.silenceChanges.get();
        h.clock.advance(Duration.ofSeconds(1801));
        h.manager.sweep();
        assertThat(h.silenceChanges.get()).isEqualTo(before + 1);
        assertThat(h.manager.anySilent()).isFalse();
        assertThat(h.seen("SUBSCRIBE")).hasSize(2);
    }
}
