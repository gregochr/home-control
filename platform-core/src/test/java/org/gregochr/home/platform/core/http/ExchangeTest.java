package org.gregochr.home.platform.core.http;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.io.IOException;
import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ExchangeTest {

    private static final HttpHeaders HEADERS = HttpHeaders.of(Map.of("a", List.of("b")), (name, value) -> true);

    @Test
    void anAnswerCopiesItsBodyIn() {
        byte[] body = {1, 2, 3};
        Exchange.Answered answered = new Exchange.Answered(200, HEADERS, body);

        body[0] = 9;

        assertThat(answered.body()).containsExactly(1, 2, 3);
    }

    @Test
    void anAnswerCopiesItsBodyOut() {
        Exchange.Answered answered = new Exchange.Answered(200, HEADERS, new byte[] {1, 2, 3});

        answered.body()[0] = 9;

        assertThat(answered.body()).containsExactly(1, 2, 3);
    }

    @Test
    void anAnswerIsEqualToOneWithTheSameStatusHeadersAndBodyBytes() {
        Exchange.Answered answered = new Exchange.Answered(200, HEADERS, new byte[] {1, 2});

        assertThat(answered).isEqualTo(new Exchange.Answered(200, HEADERS, new byte[] {1, 2}))
            .hasSameHashCodeAs(new Exchange.Answered(200, HEADERS, new byte[] {1, 2}));
        assertThat(answered).isNotEqualTo(new Exchange.Answered(201, HEADERS, new byte[] {1, 2}))
            .isNotEqualTo(new Exchange.Answered(200, HttpHeaders.of(Map.of(), (name, value) -> true),
                new byte[] {1, 2}))
            .isNotEqualTo(new Exchange.Answered(200, HEADERS, new byte[] {1, 3}))
            .isNotEqualTo(new Exchange.TimedOut())
            .isNotEqualTo(null);
    }

    @Test
    void anAnswersTextShowsTheStatusAndTheSizeButNotTheBody() {
        assertThat(new Exchange.Answered(204, HEADERS, new byte[] {7, 7, 7}))
            .hasToString("Answered[status=204, bodyBytes=3]");
    }

    @Test
    void anAnswerNeedsHeadersAndABody() {
        assertThatNullPointerException().isThrownBy(() -> new Exchange.Answered(200, null, new byte[0]))
            .withMessage("headers");
        assertThatNullPointerException().isThrownBy(() -> new Exchange.Answered(200, HEADERS, null))
            .withMessage("body");
    }

    @Test
    void aFailureNeedsAKindAndACause() {
        IOException cause = new IOException();

        assertThatNullPointerException().isThrownBy(() -> new Exchange.Failed(null, cause, false))
            .withMessage("kind");
        assertThatNullPointerException().isThrownBy(() -> new Exchange.Failed(FailureKind.OTHER, null, false))
            .withMessage("cause");
        assertThat(new Exchange.Failed(FailureKind.RESET, cause, true).responseStarted()).isTrue();
    }
}
