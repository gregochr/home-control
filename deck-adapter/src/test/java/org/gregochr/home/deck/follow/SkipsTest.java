package org.gregochr.home.deck.follow;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.deck.testing.LogCapture;
import org.junit.jupiter.api.Test;

/** When a stream has got past what it skipped, and what is logged of a skip. */
class SkipsTest {

    private static final String RUN = "run1";

    private final Skips skips = new Skips();

    private static StreamEvent event(String type, String epoch, long seq) {
        return new StreamEvent(type, "hue", epoch, seq, null, "rooms/lounge", null, "null");
    }

    @Test
    void itHasRecoveredOnceAnEventAtOrAfterTheSkippedOneIsTaken() {
        skips.skipped(event("state", RUN, 5), false);

        skips.taken(event("snapshot", RUN, 4), true);
        assertThat(skips.takeRecovered()).isFalse();
        skips.taken(event("state", RUN, 5), false);
        assertThat(skips.takeRecovered()).isTrue();
        assertThat(skips.takeRecovered()).as("told once").isFalse();
    }

    @Test
    void aSnapshotOfAnotherEpochIsPastIt() {
        skips.skipped(event("state", RUN, 5), false);

        skips.taken(event("snapshot", "run2", 1), true);

        assertThat(skips.takeRecovered()).isTrue();
    }

    @Test
    void anyGoodSnapshotStandsInForAnUnusableOne() {
        skips.skipped(event("snapshot", RUN, 5), true);

        skips.taken(event("snapshot", RUN, 3), true);

        assertThat(skips.takeRecovered()).isTrue();
    }

    @Test
    void anEarlierSkipDoesNotBringTheMarkBack() {
        skips.skipped(event("state", RUN, 9), false);
        skips.skipped(event("state", RUN, 4), false);

        skips.taken(event("state", RUN, 6), false);

        assertThat(skips.takeRecovered()).isFalse();
        assertThat(skips.count()).isEqualTo(2);
    }

    @Test
    void anUnusableSnapshotIsSaidOnceUntilOneIsTakenHoweverItsSeqMoves() {
        try (LogCapture log = new LogCapture()) {
            skips.skipped(event("snapshot", RUN, 1), true);
            skips.skipped(event("snapshot", RUN, 2), true);
            skips.taken(event("snapshot", RUN, 3), true);
            skips.skipped(event("snapshot", RUN, 4), true);

            assertThat(log.messages()).containsExactly(
                "The hue stream skipped an event its handler cannot use: type snapshot, seq 1",
                "The hue stream skipped an event its handler cannot use: type snapshot, seq 4");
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
    void onlySoManyDistinctSkipsAreRemembered() {
        try (LogCapture log = new LogCapture()) {
            for (long seq = 1; seq <= 65; seq++) {
                skips.skipped(event("state", RUN, seq), false);
            }
            skips.skipped(event("state", RUN, 65), false);
            assertThat(log.messages()).hasSize(65);

            skips.skipped(event("state", RUN, 1), false);

            assertThat(log.messages()).as("the oldest was forgotten").hasSize(66);
        }
    }

    @Test
    void theCauseOfAnUnusableEventIsKept() {
        IllegalStateException cause = new IllegalStateException("no");

        assertThat(new UnusableEvent("never", cause)).hasCause(cause).hasMessage("never");
    }
}
