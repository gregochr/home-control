package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.junit.jupiter.api.Test;

/** Rules of version 3 that no evening and no random run reaches. */
class TruthTest {

    private static final long AT = Duration.ofHours(1).toNanos();

    /** A room owed its music, on which something else is then chosen. */
    private static Truth owedThenChosen() {
        Truth truth = new Truth();
        truth.pressedMusic(List.of(1, 2), AT, true);
        truth.armedByPress(List.of(1, 2), AT, true);
        truth.switched(List.of(1), false, AT + Duration.ofSeconds(1).toNanos());
        return truth;
    }

    @Test
    void aDebtEndedByAnotherChoiceGoesToAnHeirFoundWithinTenSeconds() {
        Truth truth = owedThenChosen();
        long soon = AT + Duration.ofSeconds(9).toNanos();
        assertThat(truth.owed(1, soon)).isFalse();

        truth.heir(1, 2, soon, true);

        assertThat(truth.owed(2, soon)).isTrue();
    }

    @Test
    void itIsNotKeptLongerThanTenSeconds() {
        Truth truth = owedThenChosen();
        long late = AT + Duration.ofSeconds(12).toNanos();

        truth.heir(1, 2, late, true);

        assertThat(truth.owed(2, late)).isFalse();
    }

    @Test
    void anHeirThatDoesNotShowOurAddressGetsNothing() {
        Truth truth = owedThenChosen();
        long soon = AT + Duration.ofSeconds(9).toNanos();

        truth.heir(1, 2, soon, false);

        assertThat(truth.owed(2, soon)).isFalse();
    }
}
