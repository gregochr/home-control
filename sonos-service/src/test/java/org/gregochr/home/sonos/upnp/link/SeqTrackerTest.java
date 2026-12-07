package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.upnp.link.SeqTracker.Verdict;
import org.junit.jupiter.api.Test;

class SeqTrackerTest {

    private final SeqTracker tracker = new SeqTracker();

    @Test
    void theFirstEventOfANewSidWithSeqZeroIsTheStartingState() {
        assertThat(tracker.accept(0)).isEqualTo(Verdict.APPLY);
        assertThat(tracker.accept(1)).isEqualTo(Verdict.APPLY);
        assertThat(tracker.accept(2)).isEqualTo(Verdict.APPLY);
    }

    @Test
    void aFirstEventAboveZeroIsAGapAndTheNextOneFollowsOn() {
        assertThat(tracker.accept(5)).isEqualTo(Verdict.GAP);
        assertThat(tracker.accept(6)).isEqualTo(Verdict.APPLY);
    }

    @Test
    void aDuplicateOrOlderEventIsDropped() {
        tracker.accept(0);
        tracker.accept(1);
        assertThat(tracker.accept(1)).isEqualTo(Verdict.DROP);
        assertThat(tracker.accept(0)).isEqualTo(Verdict.DROP);
        assertThat(tracker.accept(2)).isEqualTo(Verdict.APPLY);
    }

    @Test
    void aSkippedEventIsAGapAndTheTrackerMovesUpToIt() {
        tracker.accept(0);
        assertThat(tracker.accept(3)).isEqualTo(Verdict.GAP);
        assertThat(tracker.accept(3)).isEqualTo(Verdict.DROP);
        assertThat(tracker.accept(4)).isEqualTo(Verdict.APPLY);
    }

    @Test
    void theSequenceWrapsFromTheMaximumToOne() {
        assertThat(tracker.accept(4_294_967_295L)).isEqualTo(Verdict.GAP);
        assertThat(tracker.accept(1)).isEqualTo(Verdict.APPLY);
        assertThat(tracker.accept(2)).isEqualTo(Verdict.APPLY);
    }

    @Test
    void justBeforeTheWrapTheNextEventIsAnOrdinaryOne() {
        assertThat(tracker.accept(4_294_967_294L)).isEqualTo(Verdict.GAP);
        assertThat(tracker.accept(4_294_967_295L)).isEqualTo(Verdict.APPLY);
        assertThat(tracker.accept(1)).isEqualTo(Verdict.APPLY);
        assertThat(tracker.accept(0)).isEqualTo(Verdict.DROP);
    }
}
