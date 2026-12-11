package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Gate;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** One fetch against a speaker under the service's bounds, without the cache or the assembler. */
class ArtFetchesTest {

    private static final ArtPath PATH = ArtShape.path("/getaa?s=1").orElseThrow();

    private final FakeSonos sonos = new FakeSonos();
    private final ExecutorService pool = Executors.newCachedThreadPool();

    @AfterEach
    void stop() {
        sonos.art().unhold();
        pool.shutdownNow();
    }

    private ArtFetches fetches(int waiters) {
        ArtLimits limits = new ArtLimits(Duration.ofSeconds(TestPatience.SECONDS),
            Duration.ofSeconds(3), 4, 1, waiters, 64, 1024L * 1024, Duration.ofMinutes(10),
            Duration.ofSeconds(60), Duration.ofSeconds(10));
        return new ArtFetches(sonos.art(), limits, new ManualTicker());
    }

    @Test
    void everyKindOfResultBecomesItsAnswerAndOneDebugLineWithNoReference() {
        ArtFetches fetches = fetches(16);
        try (LogCapture logs = new LogCapture()) {
            sonos.art().of(1, new ArtResult.Refused(ArtRefusal.SUBNET));
            assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.NO_ART);
            sonos.art().of(1, new ArtResult.NotFound());
            assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.NO_ART);
            sonos.art().of(1, new ArtResult.SpeakerError());
            assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.DEVICE_ERROR);
            sonos.art().of(1, new ArtResult.TimedOut());
            assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.TIMED_OUT);
            sonos.art().of(1, new ArtResult.SourceGone());
            assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.SOURCE_GONE);

            assertThat(logs.everything()).hasSize(5).allSatisfy(line -> assertThat(line)
                .startsWith("Art fetch ended: outcome=").contains("type=none bytes=0 elapsedMs=0")
                .doesNotContain("getaa"));
        }
    }

    @Test
    void anImageIsAnImageAnswer() {
        sonos.art().of(1, ArtRig.PNG);

        assertThat(fetches(16).load(FakeIds.player(1), PATH)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));
    }

    @Test
    void aRequestPastTheWaiterCapIsBusyAtOnceWhileOthersWaitForTheSlot() throws Exception {
        ArtFetches fetches = fetches(1);
        sonos.art().of(1, ArtRig.PNG);
        Gate gate = sonos.art().hold();
        Future<ArtAnswer> running = pool.submit(() -> fetches.load(FakeIds.player(1), PATH));
        gate.awaitEntered();
        Future<ArtAnswer> waiting = pool.submit(() -> fetches.load(FakeIds.player(1), PATH));
        Eventually.await("one request waits for the slot", () -> fetches.slotWaiters(FakeIds.player(1)) == 1);

        assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.BUSY);

        assertThat(fetches.slotWaiters(FakeIds.player(1))).isEqualTo(1);
        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(fetches.slotWaiters(FakeIds.player(1))).isZero();
        assertThat(sonos.art().mostConcurrent(1)).isEqualTo(1);
    }

    @Test
    void nobodyWaitsForASpeakerNobodyAskedYet() {
        assertThat(fetches(1).slotWaiters(FakeIds.player(3))).isZero();
    }

    @Test
    void aThreadThatIsInterruptedWhileWaitingForASlotIsBusyAndStaysInterrupted() {
        ArtFetches fetches = fetches(16);
        Thread.currentThread().interrupt();
        try {
            assertThat(fetches.load(FakeIds.player(1), PATH)).isEqualTo(ArtAnswer.BUSY);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(fetches.slotWaiters(FakeIds.player(1))).isZero();
        } finally {
            Thread.interrupted();
        }
        assertThat(sonos.art().fetches(1)).isZero();
    }
}
