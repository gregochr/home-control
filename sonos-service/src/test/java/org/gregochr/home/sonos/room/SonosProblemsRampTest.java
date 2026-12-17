package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

/** The two refusals of a {@code DELETE} of a ramp. */
class SonosProblemsRampTest {

    @Test
    void noRampIsANotFoundWithItsReason() {
        var problem = SonosProblems.noRamp().problem();

        assertThat(problem.type()).isEqualTo(ProblemType.NOT_FOUND);
        assertThat(problem.extensions()).containsEntry("reason", "no-ramp");
    }

    @Test
    void aRampThatIsEndingIsAConflictWithItsReason() {
        var problem = SonosProblems.rampEnding().problem();

        assertThat(problem.type()).isEqualTo(ProblemType.CONFLICT);
        assertThat(problem.extensions()).containsEntry("reason", "ramp-ending");
    }
}
