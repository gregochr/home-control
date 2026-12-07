package org.gregochr.home.platform.core.http;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.util.List;
import java.util.Locale;

/** Says what a failed HTTP exchange meant, from what the HTTP client threw. */
public final class FailureClassifier {

    private static final List<String> RESET_WORDS = List.of("reset", "eof", "closed", "no bytes");

    private FailureClassifier() {
    }

    /**
     * Says what a failure meant. The HTTP client wraps the real cause, so the cause chain is walked from the outside
     * in and the first exception that means something decides. Nothing here reads a message, except to spot a reset.
     *
     * @param failure what the HTTP client threw
     * @param responseStarted whether the response headers had arrived
     * @return {@link Exchange.TooLarge}, {@link Exchange.TimedOut} or {@link Exchange.Failed}
     */
    public static Exchange.Unsuccessful classify(Throwable failure, boolean responseStarted) {
        for (Throwable current : Causes.chain(failure)) {
            Exchange.Unsuccessful meaning = meaning(current, responseStarted, failure);
            if (meaning != null) {
                return meaning;
            }
        }
        return new Exchange.Failed(FailureKind.OTHER, failure, responseStarted);
    }

    private static Exchange.Unsuccessful meaning(Throwable t, boolean responseStarted, Throwable whole) {
        if (t instanceof BodyTooLargeException tooLarge) {
            return new Exchange.TooLarge(tooLarge.status(), tooLarge.limit());
        }
        if (t instanceof HttpConnectTimeoutException || t instanceof NoRouteToHostException
                || t instanceof UnresolvedAddressException) {
            return new Exchange.Failed(FailureKind.NO_ROUTE, whole, responseStarted);
        }
        if (t instanceof HttpTimeoutException) {
            return new Exchange.TimedOut();
        }
        if (t instanceof ConnectException) {
            return new Exchange.Failed(FailureKind.CONNECT_REFUSED, whole, responseStarted);
        }
        if (t instanceof IOException io && looksLikeReset(io)) {
            return new Exchange.Failed(FailureKind.RESET, whole, responseStarted);
        }
        return null;
    }

    private static boolean looksLikeReset(IOException io) {
        if (io instanceof EOFException || io instanceof ClosedChannelException) {
            return true;
        }
        String message = io.getMessage();
        if (message == null) {
            return false;
        }
        String lower = message.toLowerCase(Locale.ROOT);
        return RESET_WORDS.stream().anyMatch(lower::contains);
    }
}
