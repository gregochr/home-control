package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;

import org.junit.jupiter.api.Test;

class CallResultTest {

    private static final List<CallResult.Failure<String>> FAILURES = List.of(
        new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY),
        new CallResult.Unreachable<>(Reason.RESET, Step.PAUSE),
        new CallResult.TimedOut<>(Step.NEXT, true),
        new CallResult.ApiDisabled<>(Step.BROWSE),
        new CallResult.BadAnswer<>(Step.GET_VOLUME, BadReason.TOO_LARGE));

    @Test
    void mapChangesASuccessAndKeepsAFailureAsItWas() {
        CallResult<Integer> mapped = new CallResult.Ok<>("abc").map(String::length);

        assertThat(mapped).isEqualTo(new CallResult.Ok<>(3));
        for (CallResult.Failure<String> failure : FAILURES) {
            CallResult<Integer> kept = failure.map(String::length);
            assertThat(kept).isEqualTo(failure.retype());
            assertThat(kept).isInstanceOf(failure.getClass());
        }
    }

    @Test
    void flatMapFollowsASuccessAndKeepsAFailureAsItWas() {
        CallResult<Integer> followed = new CallResult.Ok<>("abc")
            .flatMap(text -> new CallResult.TimedOut<Integer>(Step.MEDIA_INFO, false));

        assertThat(followed).isEqualTo(new CallResult.TimedOut<Integer>(Step.MEDIA_INFO, false));
        assertThat(new CallResult.Ok<>("abc").flatMap(text -> new CallResult.Ok<>(text + "d")))
            .isEqualTo(new CallResult.Ok<>("abcd"));
        for (CallResult.Failure<String> failure : FAILURES) {
            CallResult<Integer> kept = failure.flatMap(text -> new CallResult.Ok<>(1));
            assertThat(kept).isEqualTo(failure.retype());
        }
    }

    @Test
    void aSuccessPrintsOnlyTheTypeOfItsValue() {
        assertThat(new CallResult.Ok<>("secret-uri").toString()).isEqualTo("Ok[type=String]");
        assertThat(new CallResult.Ok<>(List.of("x")).toString()).doesNotContain("x]");
        assertThat(new CallResult.Ok<Void>(null).toString()).isEqualTo("Ok[type=none]");
    }

    @Test
    void everyKindHasItsName() {
        assertThat(new CallResult.Ok<>("x").kind()).isEqualTo("ok");
        assertThat(FAILURES.stream().map(CallResult::kind)).containsExactly("refused", "unreachable", "timed-out",
            "api-disabled", "bad-answer");
    }

    @Test
    void everyFailureNamesItsStep() {
        assertThat(FAILURES.stream().map(CallResult.Failure::step)).containsExactly(Step.PLAY, Step.PAUSE,
            Step.NEXT, Step.BROWSE, Step.GET_VOLUME);
    }

    @Test
    void retypingKeepsEveryField() {
        CallResult.Refused<String> refused = new CallResult.Refused<>(Refusal.OTHER, 501, Step.PLAY);
        CallResult.TimedOut<String> timedOut = new CallResult.TimedOut<>(Step.PLAY, true);

        assertThat(refused.<Integer>retype()).isEqualTo(new CallResult.Refused<Integer>(Refusal.OTHER, 501, Step.PLAY));
        assertThat(timedOut.<Integer>retype()).isEqualTo(new CallResult.TimedOut<Integer>(Step.PLAY, true));
        assertThat(timedOut.<Integer>retype()).isNotEqualTo(new CallResult.TimedOut<Integer>(Step.PLAY, false));
    }

    @Test
    void failuresRejectMissingParts() {
        assertThatThrownBy(() -> new CallResult.Refused<String>(null, 1, Step.PLAY))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.Refused<String>(Refusal.OTHER, 1, null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.Unreachable<String>(null, Step.PLAY))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.Unreachable<String>(Reason.RESET, null))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.TimedOut<String>(null, true))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.ApiDisabled<String>(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.BadAnswer<String>(null, BadReason.TOO_LARGE))
            .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new CallResult.BadAnswer<String>(Step.PLAY, null))
            .isInstanceOf(NullPointerException.class);
    }
}
