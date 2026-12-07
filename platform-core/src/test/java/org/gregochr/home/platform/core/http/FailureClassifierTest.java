package org.gregochr.home.platform.core.http;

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
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

import org.junit.jupiter.api.Test;

/** One test per row of the exception mapping table, each with the wrapping the HTTP client adds. */
class FailureClassifierTest {

    private static Exchange.Unsuccessful classify(Throwable cause) {
        return FailureClassifier.classify(new ExecutionException(cause), false);
    }

    private static Exchange.Failed failed(FailureKind kind, Throwable cause, boolean responseStarted) {
        return new Exchange.Failed(kind, cause, responseStarted);
    }

    @Test
    void connectionRefusedIsConnectRefused() {
        Throwable wrapped = new ExecutionException(new ConnectException());

        assertThat(FailureClassifier.classify(wrapped, false))
            .isEqualTo(failed(FailureKind.CONNECT_REFUSED, wrapped, false));
    }

    @Test
    void noRouteToHostIsNoRoute() {
        assertThat(classify(new NoRouteToHostException("no route"))).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.NO_ROUTE));
    }

    @Test
    void anUnresolvedAddressIsNoRoute() {
        assertThat(classify(new UnresolvedAddressException())).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.NO_ROUTE));
    }

    @Test
    void aConnectTimeoutIsNoRouteAndNotATimeout() {
        assertThat(classify(new HttpConnectTimeoutException("connect timed out")))
            .isInstanceOfSatisfying(Exchange.Failed.class,
                failed -> assertThat(failed.kind()).isEqualTo(FailureKind.NO_ROUTE));
    }

    @Test
    void anEndOfFileIsReset() {
        assertThat(classify(new EOFException())).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.RESET));
    }

    @Test
    void aClosedChannelIsReset() {
        assertThat(classify(new ClosedChannelException())).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.RESET));
    }

    @Test
    void anIoFailureWhoseMessageSaysResetEofClosedOrNoBytesIsReset() {
        for (IOException io : new IOException[] {new SocketException("Connection reset"),
            new IOException("Unexpected EOF"), new IOException("Channel Closed"),
            new IOException("HTTP/1.1 header parser received no bytes")}) {
            assertThat(classify(io)).as(io.getMessage()).isInstanceOfSatisfying(Exchange.Failed.class,
                failed -> assertThat(failed.kind()).isEqualTo(FailureKind.RESET));
        }
    }

    @Test
    void aHeaderTimeoutIsATimeOut() {
        assertThat(classify(new HttpTimeoutException("request timed out"))).isEqualTo(new Exchange.TimedOut());
    }

    @Test
    void aBodyOverTheCapIsTooLargeWithTheResponsesStatus() {
        assertThat(classify(new BodyTooLargeException(207, 50))).isEqualTo(new Exchange.TooLarge(207, 50));
    }

    @Test
    void theRealCauseIsFoundThroughSeveralWrappers() {
        Throwable wrapped = new CompletionException(new ExecutionException(new IOException("wrapped",
            new ConnectException())));

        assertThat(FailureClassifier.classify(wrapped, true))
            .isEqualTo(failed(FailureKind.CONNECT_REFUSED, wrapped, true));
    }

    @Test
    void theOutermostMeaningWins() {
        IOException outer = new IOException("Connection reset", new ConnectException());

        assertThat(classify(outer)).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.RESET));
    }

    @Test
    void theFailureIsKeptWhole() {
        ExecutionException whole = new ExecutionException(new EOFException());

        assertThat(FailureClassifier.classify(whole, false)).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.cause()).isSameAs(whole));
    }

    @Test
    void whetherTheResponseHadStartedIsKept() {
        assertThat(FailureClassifier.classify(new EOFException(), true)).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.responseStarted()).isTrue());
        assertThat(FailureClassifier.classify(new EOFException(), false)).isInstanceOfSatisfying(
            Exchange.Failed.class, failed -> assertThat(failed.responseStarted()).isFalse());
    }

    @Test
    void somethingUnknownIsOther() {
        IllegalStateException unknown = new IllegalStateException("secret detail");

        assertThat(FailureClassifier.classify(unknown, false)).isEqualTo(failed(FailureKind.OTHER, unknown, false));
    }

    @Test
    void anIoFailureWithNoMessageAndNoMeaningIsOther() {
        assertThat(classify(new IOException())).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.OTHER));
    }

    @Test
    void aMeaningfulCauseBeyondTheDepthLimitIsNotFound() {
        Throwable deep = new ConnectException();
        for (int depth = 0; depth < Causes.MAX_DEPTH; depth++) {
            deep = new Exception("level " + depth, deep);
        }

        assertThat(FailureClassifier.classify(deep, false)).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.OTHER));
    }

    @Test
    void aMeaningfulCauseJustInsideTheDepthLimitIsFound() {
        Throwable deep = new ConnectException();
        for (int depth = 0; depth < Causes.MAX_DEPTH - 1; depth++) {
            deep = new Exception("level " + depth, deep);
        }

        assertThat(FailureClassifier.classify(deep, false)).isInstanceOfSatisfying(Exchange.Failed.class,
            failed -> assertThat(failed.kind()).isEqualTo(FailureKind.CONNECT_REFUSED));
    }
}
