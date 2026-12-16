package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.sonos.art.OutsideFetchRig.HOST;
import static org.gregochr.home.sonos.art.OutsideFetchRig.OTHER;

import java.util.List;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.Fetched;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideTarget;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Gate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The slots an outside fetch takes: 1 per host, the global ones it shares with speaker fetches, and the waiters. */
class ArtFetchesOutsideSlotsTest {

    private static final ArtPath SPEAKER_PATH = ArtShape.path("/getaa?s=1").orElseThrow();

    private final OutsideFetchRig rig = new OutsideFetchRig();

    @AfterEach
    void stop() {
        rig.stop();
    }

    private ArtAnswer load(ArtFetches fetches, String host) {
        return rig.load(fetches, host);
    }

    @Test
    void theLookupHappensBeforeAnySlotIsTakenSoHungLookupsNeverHoldBackSpeakerArt() throws Exception {
        ArtFetches fetches = rig.fetches(16, 1);
        rig.sonos.art().of(1, ArtRig.PNG);
        Gate lookups = rig.outside.holdLookups();
        Future<ArtAnswer> hung = rig.pool.submit(() -> load(fetches, HOST));
        lookups.awaitEntered();

        ArtAnswer speaker = fetches.load(FakeIds.player(1), SPEAKER_PATH, rig.deadline());

        assertThat(speaker).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));
        assertThat(fetches.sourcesHeld()).as("the hung lookup holds no slot").isZero();
        assertThat(fetches.slotWaiters()).isZero();
        rig.outside.unhold();
        lookups.release();
        assertThat(hung.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isEqualTo(ArtAnswer.NO_ART);
    }

    @Test
    void oneFetchAtATimeToAHostWhileAnotherHostRunsAtTheSameTime() throws Exception {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.of(HOST, ArtRig.PNG);
        rig.outside.of(OTHER, ArtRig.PNG);
        Gate gate = rig.outside.hold();
        Future<ArtAnswer> first = rig.pool.submit(() -> load(fetches, HOST));
        Future<ArtAnswer> elsewhere = rig.pool.submit(() -> load(fetches, OTHER));
        Eventually.await("both hosts are being fetched from",
            () -> rig.outside.fetches(HOST) == 1 && rig.outside.fetches(OTHER) == 1);
        Future<ArtAnswer> second = rig.pool.submit(() -> load(fetches, HOST));
        Eventually.await("the second request for the host waits for its slot", () -> fetches.slotWaiters() == 1);

        assertThat(rig.outside.fetches(HOST)).isEqualTo(1);
        gate.release();

        assertThat(first.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(elsewhere.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(rig.outside.mostConcurrent(HOST)).isEqualTo(1);
        assertThat(fetches.sourcesHeld()).as("the per-host map is empty again").isZero();
    }

    @Test
    void aHostsRequestPastTheWaiterCapIsBusyAtOnce() throws Exception {
        ArtFetches fetches = rig.fetches(1, 4);
        rig.outside.of(HOST, ArtRig.PNG);
        Gate gate = rig.outside.hold();
        Future<ArtAnswer> running = rig.pool.submit(() -> load(fetches, HOST));
        gate.awaitEntered();
        Future<ArtAnswer> waiting = rig.pool.submit(() -> load(fetches, HOST));
        Eventually.await("one request waits for the host's slot", () -> fetches.slotWaiters() == 1);

        assertThat(load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);

        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void speakerFetchesAndOutsideFetchesShareTheGlobalSlots() throws Exception {
        ArtFetches fetches = rig.fetches(16, 1);
        rig.sonos.art().of(1, ArtRig.PNG);
        rig.outside.of(HOST, ArtRig.PNG);
        Gate gate = rig.sonos.art().hold();
        Future<ArtAnswer> speaker = rig.pool.submit(
            () -> fetches.load(FakeIds.player(1), SPEAKER_PATH, rig.deadline()));
        gate.awaitEntered();
        Future<ArtAnswer> waiting = rig.pool.submit(() -> load(fetches, HOST));
        Eventually.await("the outside fetch waits for the one global slot", () -> fetches.slotWaiters() == 1);

        assertThat(rig.outside.fetches(HOST)).isZero();
        gate.release();

        assertThat(speaker.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(waiting.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(fetches.sourcesHeld()).isZero();
    }

    @Test
    void aHostWhoseSlotIsHeldAndWhoseWaitHasPassedIsBusy() throws Exception {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.of(HOST, ArtRig.PNG);
        Gate gate = rig.outside.hold();
        Future<ArtAnswer> running = rig.pool.submit(() -> load(fetches, HOST));
        gate.awaitEntered();
        Deadline flight = rig.deadline();
        rig.ticker.advance(TestPatience.SOCKET.plusSeconds(1));

        assertThat(fetches.loadOutside(OutsideFetchRig.target(HOST), flight)).isEqualTo(ArtAnswer.BUSY);

        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
    }

    @Test
    void aThreadInterruptedWhileWaitingForTheHostsSlotIsBusyAndStaysInterrupted() throws Exception {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.of(HOST, ArtRig.PNG);
        Gate gate = rig.outside.hold();
        Future<ArtAnswer> running = rig.pool.submit(() -> load(fetches, HOST));
        gate.awaitEntered();
        Thread.currentThread().interrupt();
        try {
            assertThat(load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
            assertThat(fetches.slotWaiters()).isZero();
        } finally {
            Thread.interrupted();
        }
        gate.release();
        assertThat(running.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(1);
    }

    @Test
    void theSlotsAreGivenBackWhenTheFetchThrows() {
        AtomicBoolean thrown = new AtomicBoolean();
        OutsideArtSource failing = new OutsideArtSource() {
            @Override
            public Resolution resolve(OutsideHost host, Deadline deadline) {
                return rig.outside.resolve(host, deadline);
            }

            @Override
            public Fetched fetch(OutsideTarget target, Resolution.Pinned pinned, Deadline deadline) {
                if (!thrown.getAndSet(true)) {
                    throw new IllegalStateException("the fetch fails");
                }
                return rig.outside.fetch(target, pinned, deadline);
            }
        };
        ArtLimits limits = rig.limits(16, 1);
        ArtFetches broken = new ArtFetches(rig.sonos.art(), failing, rig.rules, rig.ticker,
            new FetchSlots(limits, rig.ticker, new WaiterBudget(16)), new OutsideRate(rig.ticker, 60));

        assertThatThrownBy(() -> rig.load(broken, HOST)).isInstanceOf(IllegalStateException.class);

        assertThat(broken.sourcesHeld()).isZero();
        rig.outside.of(OutsideFetchRig.OTHER, ArtRig.PNG);
        assertThat(rig.load(broken, OutsideFetchRig.OTHER)).as("the global and outside slots are free again")
            .isInstanceOf(ArtAnswer.Image.class);
        assertThat(broken.slotWaiters()).isZero();
    }

    @Test
    void twoRequestsThatBothSawATokenBeforeEitherTookItLeaveOneBusyAndOneFetch() throws Exception {
        ArtFetches fetches = rig.fetches(16, 4, 1);
        rig.outside.of(HOST, ArtRig.PNG);
        rig.outside.of(OTHER, ArtRig.PNG);
        Gate lookups = rig.outside.holdLookups();
        Future<ArtAnswer> first = rig.pool.submit(() -> load(fetches, HOST));
        Future<ArtAnswer> second = rig.pool.submit(() -> load(fetches, OTHER));
        Eventually.await("both lookups arrived", () -> rig.outside.lookups(HOST) == 1
            && rig.outside.lookups(OTHER) == 1);
        rig.outside.unhold();
        lookups.release();

        ArtAnswer one = first.get(TestPatience.SECONDS, TimeUnit.SECONDS);
        ArtAnswer other = second.get(TestPatience.SECONDS, TimeUnit.SECONDS);

        assertThat(List.of(one, other)).containsExactlyInAnyOrder(ArtAnswer.BUSY, new ArtAnswer.Image(ArtRig.PNG));
        assertThat(rig.outside.fetches(HOST) + rig.outside.fetches(OTHER)).isEqualTo(1);
        assertThat(fetches.sourcesHeld()).isZero();
    }
}
