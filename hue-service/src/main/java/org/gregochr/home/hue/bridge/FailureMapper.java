package org.gregochr.home.hue.bridge;

import java.io.EOFException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.UnresolvedAddressException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import javax.net.ssl.SSLException;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import tools.jackson.databind.JsonNode;

/**
 * Turns what the HTTP client threw into a typed result (STEP-3, "Mapping exceptions to results"). The HTTP client
 * wraps the real cause, so the cause chain is walked from the outside in and the first exception that means
 * something decides. Nothing here reads a message that could hold a certificate subject, except to spot a reset.
 */
final class FailureMapper {

    private static final int MAX_DEPTH = 10;
    private static final List<String> RESET_WORDS = List.of("reset", "eof", "closed", "no bytes");

    private FailureMapper() {
    }

    static BridgeResult<JsonNode> map(Throwable failure, boolean ownDeadline) {
        Throwable innermost = failure;
        for (Throwable current : chain(failure)) {
            innermost = current;
            if (current instanceof SSLException) {
                return new Unreachable<>(Reason.TLS);
            }
        }
        for (Throwable current : chain(failure)) {
            BridgeResult<JsonNode> result = classify(current, ownDeadline);
            if (result != null) {
                return result;
            }
        }
        return new BridgeErrors<>(0, List.of("Unexpected failure talking to the bridge: "
            + innermost.getClass().getSimpleName()));
    }

    /** The failure and its causes, outermost first, to a fixed depth. */
    private static List<Throwable> chain(Throwable failure) {
        List<Throwable> chain = new ArrayList<>();
        Throwable current = failure;
        for (int depth = 0; current != null && depth < MAX_DEPTH; depth++) {
            chain.add(current);
            current = current.getCause();
        }
        return chain;
    }

    private static BridgeResult<JsonNode> classify(Throwable t, boolean ownDeadline) {
        if (t instanceof BodyTooLargeException tooLarge) {
            return new BridgeErrors<>(tooLarge.status(),
                List.of("The response was larger than the limit of " + tooLarge.limit() + " bytes"));
        }
        if (t instanceof HttpConnectTimeoutException || t instanceof NoRouteToHostException
                || t instanceof UnresolvedAddressException) {
            return new Unreachable<>(Reason.NO_ROUTE);
        }
        if (t instanceof HttpTimeoutException) {
            return new TimedOut<>(Stage.REQUEST, ownDeadline);
        }
        if (t instanceof ConnectException) {
            return new Unreachable<>(Reason.CONNECT_REFUSED);
        }
        if (t instanceof IOException io && looksLikeReset(io)) {
            return new Unreachable<>(Reason.RESET);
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
