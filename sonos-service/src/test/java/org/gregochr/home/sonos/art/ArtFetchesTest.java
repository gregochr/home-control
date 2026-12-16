package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeOutsideArt;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** One fetch against a speaker under the service's bounds, without the cache or the assembler. */
class ArtFetchesTest {

    private static final ArtPath PATH = ArtShape.path("/getaa?s=1").orElseThrow();

    private final FakeSonos sonos = new FakeSonos();
    private final ManualTicker ticker = new ManualTicker();
    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void stop() {
        sonos.art().unhold();
        pool.shutdownNow();
    }

    private ArtFetches fetches(int waiters) {
        return fetches(waiters, 4);
    }

    private ArtFetches fetches(int waiters, int slots) {
        ArtLimits limits = new ArtLimits(TestPatience.SOCKET, TestPatience.SOCKET, slots, 1, waiters, 64,
            1024L * 1024, Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
        return new ArtFetches(sonos.art(), new FakeOutsideArt(), ArtRules.defaults(), limits, ticker);
    }

    private Deadline deadline() {
        return Deadline.after(ticker, TestPatience.SOCKET);
    }

    private ArtAnswer load(ArtFetches fetches, int player) {
        return fetches.load(FakeIds.player(player), PATH, deadline());
    }

    @Test
    void everyKindOfResultBecomesItsAnswerAndOneDebugLineNamingItsKindButNoReference() {
        ArtFetches fetches = fetches(16);
        try (LogCapture logs = new LogCapture()) {
            sonos.art().of(1, new ArtResult.Refused(ArtRefusal.CONTENT_TYPE));
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.NO_ART);
            sonos.art().of(1, new ArtResult.NotFound());
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.NO_ART);
            sonos.art().of(1, new ArtResult.SpeakerError());
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.DEVICE_ERROR);
            sonos.art().of(1, new ArtResult.TimedOut());
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.TIMED_OUT);
            sonos.art().of(1, new ArtResult.SourceGone());
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.SOURCE_GONE);
            sonos.art().of(1, new ArtResult.Interrupted());
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.BUSY);
            sonos.art().of(1, new ArtResult.Busy());
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.BUSY);

            assertThat(logs.everything()).hasSize(7).allSatisfy(line -> assertThat(line)
                .startsWith("Art fetch ended: outcome=").contains("type=none bytes=0 elapsedMs=0")
                .doesNotContain("getaa"));
            assertThat(logs.everything().get(0)).contains("outcome=Refused:content-type ");
            assertThat(logs.everything()).allSatisfy(line -> assertThat(line).contains(" elapsedMs=0 source=speaker "));
            assertThat(logs.everything().get(1)).contains("outcome=NotFound ");
            assertThat(logs.everything().get(5)).contains("outcome=Interrupted ");
            assertThat(logs.everything().get(6)).contains("outcome=Busy ");
        }
    }

    @Test
    void everyKindOfRefusalIsNamedInTheLogByItsLabelAndNothingElse() {
        ArtFetches fetches = fetches(16);
        try (LogCapture logs = new LogCapture()) {
            for (ArtRefusal refusal : ArtRefusal.values()) {
                sonos.art().of(1, new ArtResult.Refused(refusal));
                load(fetches, 1);
            }

            for (int at = 0; at < ArtRefusal.values().length; at++) {
                assertThat(logs.everything().get(at))
                    .contains("outcome=Refused:" + ArtRefusal.values()[at].label() + " ");
            }
        }
    }

    @Test
    void anImageIsAnImageAnswerFetchedUnderTheDeadlineItWasGiven() {
        sonos.art().of(1, ArtRig.PNG);
        Deadline given = deadline();

        assertThat(fetches(16).load(FakeIds.player(1), PATH, given)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));
        assertThat(sonos.art().deadlines()).containsExactly(given);
    }

    @Test
    void aRequestPastTheWaiterCapIsBusyAtOnceWhileOthersWaitForTheSlot() throws Exception {
        ArtFetches fetches = fetches(1);
        sonos.art().of(1, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> running = pool.submit(() -> load(fetches, 1));
        gate.awaitEntered();
        Future<ArtAnswer> waiting = pool.submit(() -> load(fetches, 1));
        Eventually.await("one request waits for the slot", () -> fetches.slotWaiters() == 1);

        assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.BUSY);

        assertThat(fetches.slotWaiters()).isEqualTo(1);
        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(fetches.slotWaiters()).isZero();
        assertThat(sonos.art().mostConcurrent(1)).isEqualTo(1);
    }

    @Test
    void theWaiterCapIsOneTotalAcrossSpeakersNotOnePerSpeaker() throws Exception {
        ArtFetches fetches = fetches(1);
        sonos.art().of(1, ArtRig.PNG);
        sonos.art().of(2, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> runningOne = pool.submit(() -> load(fetches, 1));
        Future<ArtAnswer> runningTwo = pool.submit(() -> load(fetches, 2));
        Eventually.await("both speakers' fetches are held",
            () -> sonos.art().fetches(1) == 1 && sonos.art().fetches(2) == 1);
        Future<ArtAnswer> waitingOne = pool.submit(() -> load(fetches, 1));
        Eventually.await("one request waits for speaker one", () -> fetches.slotWaiters() == 1);

        assertThat(load(fetches, 2)).as("speaker two's request is the second waiter, so it is busy")
            .isEqualTo(ArtAnswer.BUSY);

        assertThat(fetches.slotWaiters()).isEqualTo(1);
        gate.release();
        assertThat(runningOne.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(runningTwo.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waitingOne.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void aRequestThatFindsAFreeSlotIsNeverCountedAsAWaiter() throws Exception {
        ArtFetches fetches = fetches(1);
        sonos.art().of(1, ArtRig.PNG);
        sonos.art().of(2, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> runningOne = pool.submit(() -> load(fetches, 1));
        gate.awaitEntered();
        Future<ArtAnswer> waitingOne = pool.submit(() -> load(fetches, 1));
        Eventually.await("one request waits for speaker one", () -> fetches.slotWaiters() == 1);

        Future<ArtAnswer> two = pool.submit(() -> load(fetches, 2));
        Eventually.await("speaker two's fetch is held", () -> sonos.art().fetches(2) == 1);

        assertThat(fetches.slotWaiters()).isEqualTo(1);
        gate.release();
        assertThat(two.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(runningOne.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waitingOne.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void aFlightDeadlineThatHasPassedWaitsForNoSlotAndIsBusyAtOnce() throws Exception {
        ArtFetches fetches = fetches(16);
        sonos.art().of(1, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> running = pool.submit(() -> load(fetches, 1));
        gate.awaitEntered();
        Deadline flight = deadline();
        ticker.advance(TestPatience.SOCKET.plusSeconds(1));

        assertThat(fetches.load(FakeIds.player(1), PATH, flight)).isEqualTo(ArtAnswer.BUSY);

        assertThat(fetches.slotWaiters()).isZero();
        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void theGlobalSlotsAreAlsoWaitedForAndGivenBack() throws Exception {
        ArtFetches fetches = fetches(16, 1);
        sonos.art().of(1, ArtRig.PNG);
        sonos.art().of(2, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> running = pool.submit(() -> load(fetches, 1));
        gate.awaitEntered();
        Future<ArtAnswer> waiting = pool.submit(() -> load(fetches, 2));
        Eventually.await("the second speaker's request waits for the one global slot",
            () -> fetches.slotWaiters() == 1);

        gate.release();

        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(load(fetches, 1)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(load(fetches, 2)).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void nobodyWaitsForASlotWhenNobodyAskedYet() {
        assertThat(fetches(1).slotWaiters()).isZero();
    }

    @Test
    void aThreadThatIsInterruptedWhileWaitingForASlotIsBusyAndStaysInterrupted() throws Exception {
        ArtFetches fetches = fetches(16);
        sonos.art().of(1, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> running = pool.submit(() -> load(fetches, 1));
        gate.awaitEntered();
        Thread.currentThread().interrupt();
        try {
            assertThat(load(fetches, 1)).isEqualTo(ArtAnswer.BUSY);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(fetches.slotWaiters()).isZero();
        } finally {
            Thread.interrupted();
        }
        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(sonos.art().fetches(1)).isEqualTo(1);
    }

    @Test
    void theSlotsAreGivenBackWhenTheFetchEndsEvenIfItThrows() {
        ArtFetches fetches = fetches(16, 1);
        PlayerId one = FakeIds.player(1);
        sonos.art().beforeAnswering(1, () -> {
            throw new IllegalStateException("the fetch fails");
        });

        assertThatThrownBy(() -> fetches.load(one, PATH, deadline())).isInstanceOf(IllegalStateException.class);

        // The one global slot and the player's slot are free again: neither this player nor another waits for them.
        assertThat(fetches.load(one, PATH, deadline())).isEqualTo(ArtAnswer.NO_ART);
        assertThat(fetches.load(FakeIds.player(2), PATH, deadline())).isEqualTo(ArtAnswer.NO_ART);
        assertThat(sonos.art().fetches(1)).isEqualTo(2);
    }
}
