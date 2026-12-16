package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.art.OutsideFetchRig.HOST;
import static org.gregochr.home.sonos.art.OutsideFetchRig.OTHER;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.ArtPath;
import org.gregochr.home.sonos.device.ArtShape;
import org.gregochr.home.sonos.device.Fetched;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * What a redirect holds while it is followed (ADR-0034): nothing across the hop, so a redirect to the same host or two
 * redirects that cross cannot wait on each other, and a hop in flight never takes the slots speaker art needs.
 */
class ArtFetchesRedirectSlotsTest {

    private static final ArtPath SPEAKER_PATH = ArtShape.path("/getaa?s=1").orElseThrow();
    private static final String TO_HOST = "https://art.example.com/y.jpg";
    private static final String TO_OTHER = "https://other.example.com/y.jpg";

    private final OutsideFetchRig rig = new OutsideFetchRig();

    @AfterEach
    void stop() {
        rig.stop();
    }

    /** Fetches that never wait for a slot: one that finds its slot held is busy at once. */
    private ArtFetches noWait(int slots) {
        return new ArtFetches(rig.sonos.art(), rig.outside, rig.rules, ArtRig.limits(slots, 1, 16), rig.ticker);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(TestPatience.SECONDS, TimeUnit.SECONDS)) {
                throw new AssertionError("A latch was never released");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted at a latch", e);
        }
    }

    @Test
    void aRedirectToTheSameHostNeedsNoSecondPermitOfItsOwn() {
        ArtFetches fetches = noWait(4);
        rig.outside.sequence(HOST, new Fetched.Moved("/next.jpg"), new Fetched.Done(ArtRig.PNG));

        assertThat(rig.load(fetches, HOST)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

        assertThat(fetches.sourcesHeld()).isZero();
        assertThat(fetches.globalHeld()).isZero();
        assertThat(fetches.outsideHeld()).isZero();
    }

    @Test
    void aTargetWhoseHostSlotIsHeldByAnotherFetchIsBusyAndEveryPermitOfTheRedirectIsBack() throws Exception {
        ArtFetches fetches = noWait(4);
        CountDownLatch inHost = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger hostFetches = new AtomicInteger();
        rig.outside.onFetch(host -> {
            if (HOST.equals(host) && hostFetches.incrementAndGet() == 1) {
                inHost.countDown();
                await(release);
            }
        });
        rig.outside.of(HOST, ArtRig.PNG);
        rig.outside.movesTo(OTHER, TO_HOST);
        Future<ArtAnswer> holder = rig.pool.submit(() -> rig.load(fetches, HOST));
        await(inHost);

        assertThat(rig.load(fetches, OTHER)).isEqualTo(ArtAnswer.BUSY);

        assertThat(fetches.sourcesHeld()).as("only the holder's slot").isEqualTo(1);
        assertThat(fetches.globalHeld()).isEqualTo(1);
        assertThat(fetches.outsideHeld()).isEqualTo(1);
        assertThat(fetches.slotWaiters()).isZero();
        release.countDown();
        assertThat(holder.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(fetches.sourcesHeld() + fetches.globalHeld() + fetches.outsideHeld()).isZero();
    }

    @Test
    void aFetchHoldingAHostKeepsItsPermitsWhileAnotherFetchRedirectsAndFinishesElsewhere() throws Exception {
        ArtFetches fetches = noWait(4);
        CountDownLatch inHost = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger hostFetches = new AtomicInteger();
        rig.outside.onFetch(host -> {
            if (HOST.equals(host) && hostFetches.incrementAndGet() == 1) {
                inHost.countDown();
                await(release);
            }
        });
        rig.outside.of(HOST, ArtRig.PNG);
        rig.outside.sequence(OTHER, new Fetched.Moved("https://third.example.com/z.jpg"));
        rig.outside.of("third.example.com", ArtRig.PNG);
        Future<ArtAnswer> holder = rig.pool.submit(() -> rig.load(fetches, HOST));
        await(inHost);

        assertThat(rig.load(fetches, OTHER)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

        assertThat(fetches.sourcesHeld()).as("the holder's permit was not given back by the redirect").isEqualTo(1);
        assertThat(fetches.globalHeld()).isEqualTo(1);
        assertThat(fetches.outsideHeld()).isEqualTo(1);
        release.countDown();
        assertThat(holder.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(fetches.sourcesHeld() + fetches.globalHeld() + fetches.outsideHeld()).isZero();
    }

    @Test
    void twoRedirectsThatCrossFinishAndNeitherWaitsForTheOther() throws Exception {
        ArtFetches fetches = rig.fetches(16, 4);
        CountDownLatch bothInFirstHop = new CountDownLatch(2);
        AtomicInteger arrived = new AtomicInteger();
        rig.outside.onFetch(host -> {
            if (arrived.incrementAndGet() <= 2) {
                bothInFirstHop.countDown();
                await(bothInFirstHop);
            }
        });
        rig.outside.sequence(HOST, new Fetched.Moved(TO_OTHER), new Fetched.Done(ArtRig.PNG));
        rig.outside.sequence(OTHER, new Fetched.Moved(TO_HOST), new Fetched.Done(ArtRig.JPEG));
        Future<ArtAnswer> first = rig.pool.submit(() -> rig.load(fetches, HOST));
        Future<ArtAnswer> second = rig.pool.submit(() -> rig.load(fetches, OTHER));

        assertThat(first.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);

        assertThat(fetches.sourcesHeld() + fetches.globalHeld() + fetches.outsideHeld()
            + fetches.slotWaiters()).isZero();
    }

    @Test
    void aSlowLookupOfTheTargetHoldsNoSlotSoOtherOutsideArtAndSpeakerArtAreServedAtOnce() throws Exception {
        ArtFetches fetches = rig.fetches(16, 4);
        CountDownLatch inSecondLookup = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger hostLookups = new AtomicInteger();
        rig.outside.onResolve(host -> {
            if (HOST.equals(host) && hostLookups.incrementAndGet() == 2) {
                inSecondLookup.countDown();
                await(release);
            }
        });
        rig.outside.sequence(HOST, new Fetched.Moved("/next.jpg"), new Fetched.Done(ArtRig.PNG));
        rig.outside.of(OTHER, ArtRig.JPEG);
        rig.sonos.art().of(1, ArtRig.PNG);
        Future<ArtAnswer> slow = rig.pool.submit(() -> rig.load(fetches, HOST));
        await(inSecondLookup);

        assertThat(fetches.sourcesHeld() + fetches.globalHeld() + fetches.outsideHeld()).as("nothing held").isZero();
        assertThat(rig.load(fetches, OTHER)).isEqualTo(new ArtAnswer.Image(ArtRig.JPEG));
        assertThat(fetches.load(FakeIds.player(1), SPEAKER_PATH, rig.deadline()))
            .isEqualTo(new ArtAnswer.Image(ArtRig.PNG));

        release.countDown();
        assertThat(slow.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));
    }

    @Test
    void twoOutsideFetchesInTheirSecondHopStillLeaveAGlobalSlotForSpeakerArt() throws Exception {
        ArtFetches fetches = noWait(4);
        CountDownLatch inSecondHop = new CountDownLatch(2);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger hostFetches = new AtomicInteger();
        AtomicInteger otherFetches = new AtomicInteger();
        rig.outside.onFetch(host -> {
            AtomicInteger count = HOST.equals(host) ? hostFetches : otherFetches;
            if (count.incrementAndGet() == 2) {
                inSecondHop.countDown();
                await(release);
            }
        });
        rig.outside.sequence(HOST, new Fetched.Moved("/next.jpg"), new Fetched.Done(ArtRig.PNG));
        rig.outside.sequence(OTHER, new Fetched.Moved("/next.jpg"), new Fetched.Done(ArtRig.PNG));
        rig.sonos.art().of(1, ArtRig.JPEG);
        Future<ArtAnswer> first = rig.pool.submit(() -> rig.load(fetches, HOST));
        Future<ArtAnswer> second = rig.pool.submit(() -> rig.load(fetches, OTHER));
        await(inSecondHop);

        assertThat(fetches.outsideHeld()).isEqualTo(2);
        assertThat(fetches.load(FakeIds.player(1), SPEAKER_PATH, rig.deadline()))
            .isEqualTo(new ArtAnswer.Image(ArtRig.JPEG));

        release.countDown();
        assertThat(first.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isInstanceOf(ArtAnswer.Image.class);
        Eventually.await("every slot is back", () -> fetches.globalHeld() == 0 && fetches.outsideHeld() == 0);
    }
}
