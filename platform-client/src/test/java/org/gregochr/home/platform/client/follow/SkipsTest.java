package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.client.testing.LogCapture;
import org.junit.jupiter.api.Test;

/** When a stream has got past what it skipped, and what is logged of a skip. */
class SkipsTest {

    private static final String RUN = "run1";

    private final Skips skips = new Skips();

    private static StreamEvent event(String type, String epoch, long seq) {
        return new StreamEvent(type, "hue", epoch, seq, null, "rooms/lounge", null, "null");
    }

    @Test
    void itIsPastThemOnceAnEventAtOrAfterTheSkippedOneIsTaken() {
        skips.skipped(event("state", RUN, 5), false);

        skips.taken(event("snapshot", RUN, 4), true);
        assertThat(skips.recover()).isFalse();
        skips.taken(event("state", RUN, 5), false);
        assertThat(skips.recover()).isTrue();
    }

    @Test
    void withNothingSkippedThereIsNothingToBePast() {
        try (LogCapture log = new LogCapture()) {
            assertThat(skips.recover()).isTrue();
            assertThat(log.messages()).isEmpty();
        }
    }

    @Test
    void aSnapshotOfAnotherEpochIsPastIt() {
        skips.skipped(event("state", RUN, 5), false);

        skips.taken(event("snapshot", "run2", 1), true);

        assertThat(skips.recover()).isTrue();
    }

    @Test
    void anyGoodSnapshotStandsInForAnUnusableOne() {
        skips.skipped(event("snapshot", RUN, 5), true);

        skips.taken(event("snapshot", RUN, 3), true);

        assertThat(skips.recover()).isTrue();
    }

    @Test
    void anEarlierSkipDoesNotBringTheMarkBack() {
        skips.skipped(event("state", RUN, 9), false);
        skips.skipped(event("state", RUN, 4), false);

        skips.taken(event("state", RUN, 6), false);

        assertThat(skips.recover()).isFalse();
        assertThat(skips.count()).isEqualTo(2);
    }

    @Test
    void theFirstSkipIsLoggedThenEveryHundredthAndTheCountAtTheRecovery() {
        try (LogCapture log = new LogCapture()) {
            for (long seq = 1; seq <= 201; seq++) {
                skips.skipped(event("state", RUN, seq), false);
            }
            skips.taken(event("state", RUN, 201), false);
            skips.recover();
            skips.recover();
            skips.skipped(event("state", RUN, 300), false);
            skips.taken(event("state", RUN, 300), false);
            skips.recover();

            assertThat(log.messages()).containsExactly(
                "The hue stream skipped an event its handler cannot use: type state, seq 1",
                "The hue stream has skipped 100 events without recovering",
                "The hue stream has skipped 200 events without recovering",
                "The hue stream recovered after skipping 201 events",
                "The hue stream skipped an event its handler cannot use: type state, seq 300");
        }
    }

    @Test
    void theLineNamesAtMostTheStartOfALongTypeAndNothingElseOfTheEvent() {
        try (LogCapture log = new LogCapture()) {
            skips.skipped(event("x".repeat(100), RUN, 7), false);

            assertThat(log.messages()).containsExactly(
                "The hue stream skipped an event its handler cannot use: type " + "x".repeat(40) + ", seq 7");
        }
    }

    @Test
    void theCauseOfAnUnusableEventIsKept() {
        IllegalStateException cause = new IllegalStateException("no");

        assertThat(new UnusableEvent("never", cause)).hasCause(cause).hasMessage("never");
    }
    @Test
    void theLatestEventSkippedIsTheOneToGetPast() {
        skips.skipped(event("state", RUN, 3), false);
        skips.skipped(event("state", RUN, 9), false);

        skips.taken(event("state", RUN, 5), false);

        assertThat(skips.recover()).isFalse();
    }

    @Test
    void anEarlierSkipDoesNotLowerWhatThereIsToGetPast() {
        skips.skipped(event("state", RUN, 9), false);
        skips.skipped(event("state", RUN, 3), false);

        skips.taken(event("state", RUN, 5), false);

        assertThat(skips.recover()).isFalse();
    }

    /** An unusable snapshot is stood in for by any snapshot, so the later skip of the same seq must be the mark. */
    @Test
    void theLaterSkipOfOneSeqDecidesWhatStandsInForIt() {
        skips.skipped(event("state", RUN, 5), false);
        skips.skipped(event("snapshot", RUN, 5), true);

        skips.taken(event("snapshot", RUN, 3), true);

        assertThat(skips.recover()).isTrue();
    }

    @Test
    void anEarlierEventThatIsNotASnapshotDoesNotStandInForAnUnusableOne() {
        skips.skipped(event("snapshot", RUN, 9), true);

        skips.taken(event("state", RUN, 3), false);

        assertThat(skips.recover()).isFalse();
    }

    @Test
    void anEarlierSnapshotDoesNotStandInForAnUnusableState() {
        skips.skipped(event("state", RUN, 9), false);

        skips.taken(event("snapshot", RUN, 3), true);

        assertThat(skips.recover()).isFalse();
    }
    /** A skip in another epoch is the one to get past, however low its seq: what came after the old one says nothing. */
    @Test
    void aSkipOfAnotherEpochTakesTheMarkWhateverItsSeq() {
        skips.skipped(event("state", RUN, 9), false);
        skips.skipped(event("snapshot", "run2", 3), true);

        skips.taken(event("state", "run2", 2), false);

        assertThat(skips.recover()).isFalse();
    }

}
