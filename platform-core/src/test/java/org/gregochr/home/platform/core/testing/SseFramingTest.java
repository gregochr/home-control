package org.gregochr.home.platform.core.testing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import org.junit.jupiter.api.Test;

class SseFramingTest {

    @Test
    void theIdLineAndTheDataLineOfTheFirstWholeFrameAreRead() {
        SseFraming.Frame frame = SseFraming.firstFrame("id: e-1\ndata: {\"a\":1}\n\n");

        assertThat(frame).isEqualTo(new SseFraming.Frame("e-1", "{\"a\":1}"));
    }

    @Test
    void aCommentFrameIsSkippedAndSeveralDataLinesAreJoinedWithALineFeed() {
        SseFraming.Frame frame = SseFraming.firstFrame(": heartbeat\n\nid:e-2\ndata:one\ndata: two\n\nid: e-3\n");

        assertThat(frame).isEqualTo(new SseFraming.Frame("e-2", "one\ntwo"));
    }

    @Test
    void aFrameThatIsNotWholeYetIsNotTaken() {
        assertThatIllegalArgumentException().isThrownBy(() -> SseFraming.firstFrame("id: e-1\ndata: x\n"));
    }

    @Test
    void theIdPatternTakesAnEpochAndASequenceNumberAndNothingElse() {
        assertThat(SseFraming.EVENT_ID.matcher("0a1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d-12").matches()).isTrue();
        assertThat(SseFraming.EVENT_ID.matcher("epoch-x").matches()).isFalse();
        assertThat(SseFraming.EVENT_ID.matcher("epoch 1-2").matches()).isFalse();
    }
}
