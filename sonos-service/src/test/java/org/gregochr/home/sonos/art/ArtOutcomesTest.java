package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Test;

/** What each kind of answer becomes: the outcome an endpoint turns into a response. */
class ArtOutcomesTest {

    private static final String ID = "0123456789abcdef";
    private static final ArtRequest ANY = new ArtRequest(null, mediaType -> true);

    private static ProblemType problemOf(ArtAnswer answer) {
        ArtOutcome outcome = ArtOutcomes.of(answer, ID, ANY);
        assertThat(outcome).isInstanceOf(ArtOutcome.Failed.class);
        return ((ArtOutcome.Failed) outcome).problem().type();
    }

    @Test
    void anImageTheClientAcceptsIsServedWithTheIdAsItsTag() {
        ArtOutcome outcome = ArtOutcomes.of(new ArtAnswer.Image(ArtRig.PNG), ID, ANY);

        assertThat(outcome).isEqualTo(new ArtOutcome.Served(ImageType.PNG, ArtRig.PNG.bytes(), ID));
    }

    @Test
    void anImageTheClientDoesNotAcceptIsNotAcceptable() {
        ArtRequest onlyJpeg = new ArtRequest(null, ImageType.JPEG.mime()::equals);

        ArtOutcome outcome = ArtOutcomes.of(new ArtAnswer.Image(ArtRig.PNG), ID, onlyJpeg);

        assertThat(((ArtOutcome.Failed) outcome).problem().type()).isEqualTo(ProblemType.NOT_ACCEPTABLE);
    }

    @Test
    void everyOtherAnswerIsItsOwnProblem() {
        assertThat(problemOf(ArtAnswer.NO_ART)).isEqualTo(ProblemType.NOT_FOUND);
        assertThat(problemOf(ArtAnswer.TIMED_OUT)).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(problemOf(new ArtAnswer.Offline("A speaker is offline"))).isEqualTo(ProblemType.DEVICE_OFFLINE);
        assertThat(problemOf(ArtAnswer.BUSY)).isEqualTo(ProblemType.BUSY);
        assertThat(problemOf(ArtAnswer.DEVICE_ERROR)).isEqualTo(ProblemType.DEVICE_ERROR);
    }

    @Test
    void aSourceThatHasGoneNeverLeavesTheServiceAsAnythingButOffline() {
        assertThat(problemOf(ArtAnswer.SOURCE_GONE)).isEqualTo(ProblemType.DEVICE_OFFLINE);
    }
}
