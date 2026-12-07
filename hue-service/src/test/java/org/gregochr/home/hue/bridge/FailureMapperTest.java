package org.gregochr.home.hue.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.SocketException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import javax.net.ssl.SSLException;
import javax.net.ssl.SSLHandshakeException;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.http.BodyTooLargeException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** One test per row of the exception mapping table (STEP-3), each with the wrapping the HTTP client adds. */
class FailureMapperTest {

    private static BridgeResult<JsonNode> map(Throwable cause) {
        return FailureMapper.map(new ExecutionException(cause), true);
    }

    @Test
    void connectionRefusedIsConnectRefused() {
        assertThat(map(new ConnectException())).isEqualTo(new Unreachable<>(Reason.CONNECT_REFUSED));
    }

    @Test
    void noRouteToHostIsNoRoute() {
        assertThat(map(new NoRouteToHostException("no route"))).isEqualTo(new Unreachable<>(Reason.NO_ROUTE));
    }

    @Test
    void anUnresolvedAddressIsNoRoute() {
        assertThat(map(new UnresolvedAddressException())).isEqualTo(new Unreachable<>(Reason.NO_ROUTE));
    }

    @Test
    void aConnectTimeoutIsNoRouteAndNotATimeout() {
        assertThat(map(new HttpConnectTimeoutException("connect timed out")))
            .isEqualTo(new Unreachable<>(Reason.NO_ROUTE));
    }

    @Test
    void aFailedHandshakeIsTls() {
        assertThat(map(new SSLHandshakeException("no good"))).isEqualTo(new Unreachable<>(Reason.TLS));
    }

    @Test
    void anyOtherSslExceptionIsTls() {
        assertThat(map(new SSLException("bad record"))).isEqualTo(new Unreachable<>(Reason.TLS));
    }

    @Test
    void aSslFailureWhoseMessageSaysResetIsStillTls() {
        assertThat(map(new SSLException("Connection reset"))).isEqualTo(new Unreachable<>(Reason.TLS));
    }

    @Test
    void anEndOfFileIsReset() {
        assertThat(map(new EOFException())).isEqualTo(new Unreachable<>(Reason.RESET));
    }

    @Test
    void aClosedChannelIsReset() {
        assertThat(map(new ClosedChannelException())).isEqualTo(new Unreachable<>(Reason.RESET));
    }

    @Test
    void anIoFailureWhoseMessageSaysResetEofClosedOrNoBytesIsReset() {
        assertThat(map(new SocketException("Connection reset"))).isEqualTo(new Unreachable<>(Reason.RESET));
        assertThat(map(new IOException("Unexpected EOF"))).isEqualTo(new Unreachable<>(Reason.RESET));
        assertThat(map(new IOException("Channel Closed"))).isEqualTo(new Unreachable<>(Reason.RESET));
        assertThat(map(new IOException("HTTP/1.1 header parser received no bytes")))
            .isEqualTo(new Unreachable<>(Reason.RESET));
    }

    @Test
    void aHeaderTimeoutIsATimeoutThatRanItsOwnDeadline() {
        assertThat(FailureMapper.map(new ExecutionException(new HttpTimeoutException("request timed out")), true))
            .isEqualTo(new TimedOut<>(Stage.REQUEST, true));
    }

    @Test
    void aHeaderTimeoutUnderACutShortDeadlineSaysSo() {
        assertThat(FailureMapper.map(new ExecutionException(new HttpTimeoutException("request timed out")), false))
            .isEqualTo(new TimedOut<>(Stage.REQUEST, false));
    }

    @Test
    void theRealCauseIsFoundThroughSeveralWrappers() {
        Throwable wrapped = new CompletionException(new ExecutionException(new IOException("wrapped",
            new ConnectException())));

        assertThat(FailureMapper.map(wrapped, true)).isEqualTo(new Unreachable<>(Reason.CONNECT_REFUSED));
    }

    @Test
    void aTlsFailureAnywhereInTheChainIsTlsEvenWhenAnOuterMessageSaysReset() {
        IOException outer = new IOException("Connection reset", new SSLException("inner"));

        assertThat(map(outer)).isEqualTo(new Unreachable<>(Reason.TLS));
    }

    @Test
    void aBodyOverTheCapIsADeviceErrorWithTheResponsesStatus() {
        assertThat(map(new BodyTooLargeException(200, 50))).isEqualTo(new BridgeErrors<>(200,
            List.of("The response was larger than the limit of 50 bytes")));
    }

    @Test
    void somethingUnknownIsADeviceErrorWithNoStatusAndNeverTheMessage() {
        BridgeResult<JsonNode> result = map(new IllegalStateException("secret detail"));

        assertThat(result).isEqualTo(new BridgeErrors<>(0,
            List.of("Unexpected failure talking to the bridge: IllegalStateException")));
    }

    @Test
    void anIoFailureWithNoMessageAndNoMeaningIsUnknown() {
        assertThat(map(new IOException())).isInstanceOf(BridgeErrors.class);
    }

    @Test
    void aMeaningfulCauseBeyondTheDepthLimitIsNotFound() {
        Throwable deep = new ConnectException();
        for (int depth = 0; depth < 10; depth++) {
            deep = new Exception("level " + depth, deep);
        }

        assertThat(FailureMapper.map(deep, true)).isInstanceOf(BridgeErrors.class);
    }

    @Test
    void aMeaningfulCauseJustInsideTheDepthLimitIsFound() {
        Throwable deep = new ConnectException();
        for (int depth = 0; depth < 9; depth++) {
            deep = new Exception("level " + depth, deep);
        }

        assertThat(FailureMapper.map(deep, true)).isEqualTo(new Unreachable<>(Reason.CONNECT_REFUSED));
    }
}
