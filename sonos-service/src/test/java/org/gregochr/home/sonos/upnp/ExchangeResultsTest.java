package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;


import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.http.FailureKind;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.junit.jupiter.api.Test;

class ExchangeResultsTest {

    private static Exchange.Failed failed(FailureKind kind, boolean started) {
        return new Exchange.Failed(kind, new java.io.IOException("x"), started);
    }

    @Test
    void onlyAResetBeforeAnyResponseByteIsAStaleConnection() {
        assertThat(ExchangeResults.isStaleConnection(failed(FailureKind.RESET, false))).isTrue();
        assertThat(ExchangeResults.isStaleConnection(failed(FailureKind.RESET, true))).isFalse();
        assertThat(ExchangeResults.isStaleConnection(failed(FailureKind.OTHER, false))).isFalse();
        assertThat(ExchangeResults.isStaleConnection(new Exchange.TimedOut())).isFalse();
    }

    private static CallResult<String> interpret(Exchange exchange, boolean idempotent) {
        return ExchangeResults.interpret(exchange, Step.PLAY, idempotent, true,
            (status, body) -> new CallResult.Ok<>(status + ":" + body));
    }

    @Test
    void eachExchangeBecomesItsCallResult() {
        java.net.http.HttpHeaders headers = java.net.http.HttpHeaders.of(java.util.Map.of(), (a, b) -> true);
        byte[] body = "hi".getBytes(java.nio.charset.StandardCharsets.UTF_8);

        assertThat(interpret(new Exchange.Answered(200, headers, body), true)).isEqualTo(new CallResult.Ok<>("200:hi"));
        assertThat(interpret(new Exchange.Answered(401, headers, body), true))
            .isEqualTo(new CallResult.ApiDisabled<String>(Step.PLAY));
        assertThat(interpret(new Exchange.Answered(403, headers, body), true))
            .isEqualTo(new CallResult.ApiDisabled<String>(Step.PLAY));
        assertThat(interpret(new Exchange.Answered(402, headers, body), true))
            .isEqualTo(new CallResult.Ok<>("402:hi"));
        assertThat(interpret(new Exchange.TooLarge(200, 5), true))
            .isEqualTo(new CallResult.BadAnswer<String>(Step.PLAY, BadReason.TOO_LARGE));
        assertThat(interpret(new Exchange.TimedOut(), true))
            .isEqualTo(new CallResult.TimedOut<String>(Step.PLAY, true));
        assertThat(ExchangeResults.interpret(new Exchange.TimedOut(), Step.PLAY, true, false, (s, b) -> null))
            .isEqualTo(new CallResult.TimedOut<String>(Step.PLAY, false));
        assertThat(interpret(failed(FailureKind.CONNECT_REFUSED, false), true))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.CONNECT_REFUSED, Step.PLAY));
        assertThat(interpret(failed(FailureKind.NO_ROUTE, false), true))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(interpret(failed(FailureKind.OTHER, false), true))
            .isEqualTo(new CallResult.BadAnswer<String>(Step.PLAY, BadReason.TRANSPORT_FAILURE));
    }

    @Test
    void aResetIsUnreachableOnlyAfterTheRetryOfAnIdempotentCall() {
        assertThat(interpret(failed(FailureKind.RESET, false), true))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.RESET, Step.PLAY));
        assertThat(interpret(failed(FailureKind.RESET, false), false))
            .isEqualTo(new CallResult.BadAnswer<String>(Step.PLAY, BadReason.CONNECTION_RESET));
        assertThat(interpret(failed(FailureKind.RESET, true), true))
            .isEqualTo(new CallResult.BadAnswer<String>(Step.PLAY, BadReason.CONNECTION_RESET));
    }

    private static CallResult<String> resolve(boolean idempotent, Exchange... attempts) throws InterruptedException {
        java.util.Iterator<Exchange> next = java.util.List.of(attempts).iterator();
        return ExchangeResults.resolve(next::next, Step.PLAY, idempotent, true,
            (status, body) -> new CallResult.Ok<>(status + ":" + body));
    }

    @Test
    void aRepeatAfterAStaleConnectionThatCannotReachTheSpeakerIsInDoubtNotUndelivered() throws Exception {
        Exchange stale = failed(FailureKind.RESET, false);

        assertThat(resolve(true, stale, failed(FailureKind.CONNECT_REFUSED, false)))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.RESET, Step.PLAY));
        assertThat(resolve(true, stale, failed(FailureKind.NO_ROUTE, false)))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.RESET, Step.PLAY));
    }

    @Test
    void aFirstAttemptThatCannotReachTheSpeakerIsStillUndelivered() throws Exception {
        assertThat(resolve(true, failed(FailureKind.CONNECT_REFUSED, false)))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.CONNECT_REFUSED, Step.PLAY));
        assertThat(resolve(true, failed(FailureKind.NO_ROUTE, false)))
            .isEqualTo(new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
    }

    @Test
    void aStaleConnectionIsNotRepeatedForACallThatIsNotIdempotent() throws Exception {
        assertThat(resolve(false, failed(FailureKind.RESET, false)))
            .isEqualTo(new CallResult.BadAnswer<String>(Step.PLAY, BadReason.CONNECTION_RESET));
    }

    @Test
    void aRepeatThatAnswersIsTheAnswer() throws Exception {
        java.net.http.HttpHeaders headers = java.net.http.HttpHeaders.of(java.util.Map.of(), (a, b) -> true);

        assertThat(resolve(true, failed(FailureKind.RESET, false), new Exchange.Answered(200, headers, new byte[0])))
            .isEqualTo(new CallResult.Ok<>("200:"));
    }
}
