package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.junit.jupiter.api.Test;

/** What a member write's result says about its call. */
class MemberWriteResultTest {

    @Test
    void aWriteThatMadeNoCallHasNoFailureAndNothingThatMayHaveReached() {
        MemberWrite.Result result = new MemberWrite.Result(MemberWrite.Kind.SKIPPED, null);

        assertThat(result.failure()).isNull();
        assertThat(result.mayHaveReached()).isTrue();
    }

    @Test
    void anAnsweredWriteHasNoFailure() {
        MemberWrite.Result result = new MemberWrite.Result(MemberWrite.Kind.WROTE, new CallResult.Ok<>(null));

        assertThat(result.failure()).isNull();
        assertThat(result.mayHaveReached()).isTrue();
    }

    @Test
    void aTimedOutWriteFailsAndMayHaveReached() {
        MemberWrite.Result result = new MemberWrite.Result(MemberWrite.Kind.WROTE,
            new CallResult.TimedOut<>(Step.SET_VOLUME, false));

        assertThat(result.failure()).isNotNull();
        assertThat(result.mayHaveReached()).isTrue();
    }

    @Test
    void aDisabledApiWriteFailsAndNeverReached() {
        MemberWrite.Result result = new MemberWrite.Result(MemberWrite.Kind.WROTE,
            new CallResult.ApiDisabled<>(Step.SET_VOLUME));

        assertThat(result.failure()).isNotNull();
        assertThat(result.mayHaveReached()).isFalse();
    }
}
