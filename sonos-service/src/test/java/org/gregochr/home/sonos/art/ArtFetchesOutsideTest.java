package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.art.OutsideFetchRig.HOST;

import java.time.Duration;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Outside fetches, one at a time: what each result and each failed lookup comes to, and the rate. */
class ArtFetchesOutsideTest {

    private final OutsideFetchRig rig = new OutsideFetchRig();

    @AfterEach
    void stop() {
        rig.stop();
    }

    @Test
    void anImageIsFetchedFromThePinnedAddressUnderTheDeadlineItWasGiven() {
        rig.outside.of(HOST, ArtRig.PNG);
        Deadline given = rig.deadline();

        ArtAnswer answer = rig.fetches(16, 4).loadOutside(OutsideFetchRig.target(HOST), given);

        assertThat(answer).isEqualTo(new ArtAnswer.Image(ArtRig.PNG));
        assertThat(rig.outside.deadlines()).containsExactly(given);
        assertThat(rig.outside.paths()).containsExactly("/a.png");
        assertThat(rig.outside.lookups(HOST)).isEqualTo(1);
    }

    @Test
    void everyKindOfFetchResultBecomesItsAnswerAndOneDebugLineThatNamesNoHostOrPath() {
        ArtFetches fetches = rig.fetches(16, 4, 600);
        try (LogCapture logs = new LogCapture()) {
            rig.outside.of(HOST, new ArtResult.Refused(ArtRefusal.BAD_RESPONSE));
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.NO_ART);
            rig.outside.of(HOST, new ArtResult.NotFound());
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.NO_ART);
            rig.outside.of(HOST, new ArtResult.SpeakerError());
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.DEVICE_ERROR);
            rig.outside.of(HOST, new ArtResult.TimedOut());
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.TIMED_OUT);
            rig.outside.of(HOST, new ArtResult.Busy());
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);
            rig.outside.of(HOST, new ArtResult.Interrupted());
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);

            assertThat(logs.everything()).hasSize(6).allSatisfy(line -> assertThat(line)
                .startsWith("Art fetch ended: outcome=").doesNotContain("example").doesNotContain("a.png"));
            assertThat(logs.everything().get(0)).contains("outcome=Refused:bad-response ");
            assertThat(logs.everything()).allSatisfy(line -> assertThat(line).contains(" elapsedMs=0 source=outside "));
        }
    }

    @Test
    void aFailedLookupIsItsAnswerAndNoHostIsFetchedFromAndNoSlotIsLeftHeld() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.resolves(HOST,
            new OutsideArtSource.Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS)));
        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.NO_ART);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.TimedOut()));
        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.TIMED_OUT);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.Busy()));
        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.Interrupted()));
        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);

        assertThat(rig.outside.fetches(HOST)).isZero();
        assertThat(fetches.sourcesHeld()).isZero();
    }

    @Test
    void aRefusedLookupLogsItsReasonAndTheOutsideSourceAndNoHost() {
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.resolves(HOST,
            new OutsideArtSource.Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS)));
        try (LogCapture logs = new LogCapture()) {
            rig.load(fetches, HOST);

            assertThat(logs.everything()).singleElement().satisfies(line -> assertThat(line)
                .contains("outcome=Refused:address ").contains(" elapsedMs=0 source=outside ")
                .doesNotContain("example"));
        }
    }

    @Test
    void beyondTheRatePerMinuteAFetchIsBusyAndNothingReachesTheHostUntilATokenComesBack() {
        ArtFetches fetches = rig.fetches(16, 4, 2);
        rig.outside.of(HOST, ArtRig.PNG);

        assertThat(rig.load(fetches, HOST)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(rig.load(fetches, HOST)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(2);
        assertThat(fetches.sourcesHeld()).as("the slots are given back when the rate refuses").isZero();

        rig.ticker.advance(Duration.ofSeconds(30));
        assertThat(rig.load(fetches, HOST)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(3);
    }

    @Test
    void theProductionRateIsSixtyAMinute() {
        assertThat(ArtFetches.OUTSIDE_PER_MINUTE).isEqualTo(60);
        ArtFetches fetches = rig.fetches(16, 4);
        rig.outside.of(HOST, new ArtResult.NotFound());

        for (int count = 0; count < ArtFetches.OUTSIDE_PER_MINUTE; count++) {
            assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.NO_ART);
        }

        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);
        assertThat(rig.outside.fetches(HOST)).isEqualTo(ArtFetches.OUTSIDE_PER_MINUTE);
    }

    @Test
    void anEmptyRateBucketAnswersBusyBeforeAnyLookupIsMade() {
        ArtFetches fetches = rig.fetches(16, 4, 1);
        rig.outside.of(HOST, ArtRig.PNG);
        assertThat(rig.load(fetches, HOST)).isInstanceOf(ArtAnswer.Image.class);
        assertThat(rig.outside.lookups(HOST)).isEqualTo(1);

        assertThat(rig.load(fetches, OutsideFetchRig.OTHER)).isEqualTo(ArtAnswer.BUSY);
        assertThat(rig.load(fetches, HOST)).isEqualTo(ArtAnswer.BUSY);

        assertThat(rig.outside.lookups(OutsideFetchRig.OTHER)).as("no DNS for a refused request").isZero();
        assertThat(rig.outside.lookups(HOST)).isEqualTo(1);
        assertThat(fetches.slotWaiters()).isZero();
    }

    @Test
    void nobodyHoldsASlotWhenNobodyAskedYet() {
        assertThat(rig.fetches(1, 1).sourcesHeld()).isZero();
    }
}
