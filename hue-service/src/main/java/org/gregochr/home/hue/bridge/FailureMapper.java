package org.gregochr.home.hue.bridge;

import java.util.List;

import javax.net.ssl.SSLException;

import org.gregochr.home.hue.bridge.BridgeResult.BridgeErrors;
import org.gregochr.home.hue.bridge.BridgeResult.Reason;
import org.gregochr.home.hue.bridge.BridgeResult.Stage;
import org.gregochr.home.hue.bridge.BridgeResult.TimedOut;
import org.gregochr.home.hue.bridge.BridgeResult.Unreachable;
import org.gregochr.home.platform.core.http.Causes;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.http.FailureClassifier;
import tools.jackson.databind.JsonNode;

/**
 * Turns what the HTTP client threw, or what a {@link DeadlineExchange} made of it, into a typed result (STEP-3,
 * "Mapping exceptions to results"). Reading the cause chain is {@link FailureClassifier}'s; what stays here is Hue's:
 * TLS (the chain is searched for an {@link SSLException} first, because a TLS failure can look like a reset) and the
 * words of a device error. Nothing here reads a message that could hold a certificate subject.
 */
final class FailureMapper {

    private FailureMapper() {
    }

    /** Maps a raw failure, as the event stream's HTTP exchange reports it. */
    static BridgeResult<JsonNode> map(Throwable failure, boolean ownDeadline) {
        if (isTls(Causes.chain(failure))) {
            return new Unreachable<>(Reason.TLS);
        }
        return map(FailureClassifier.classify(failure, false), ownDeadline);
    }

    /** Maps what a {@link DeadlineExchange} reported when it did not get an answer. */
    static BridgeResult<JsonNode> map(Exchange.Unsuccessful result, boolean ownDeadline) {
        return switch (result) {
            case Exchange.TooLarge tooLarge -> new BridgeErrors<>(tooLarge.status(),
                List.of("The response was larger than the limit of " + tooLarge.limit() + " bytes"));
            case Exchange.TimedOut timedOut -> new TimedOut<>(Stage.REQUEST, ownDeadline);
            case Exchange.Failed failed -> failed(failed);
        };
    }

    private static BridgeResult<JsonNode> failed(Exchange.Failed failed) {
        List<Throwable> chain = Causes.chain(failed.cause());
        if (isTls(chain)) {
            return new Unreachable<>(Reason.TLS);
        }
        return switch (failed.kind()) {
            case CONNECT_REFUSED -> new Unreachable<>(Reason.CONNECT_REFUSED);
            case NO_ROUTE -> new Unreachable<>(Reason.NO_ROUTE);
            case RESET -> new Unreachable<>(Reason.RESET);
            case OTHER -> new BridgeErrors<>(0, List.of("Unexpected failure talking to the bridge: "
                + chain.getLast().getClass().getSimpleName()));
        };
    }

    private static boolean isTls(List<Throwable> chain) {
        return chain.stream().anyMatch(SSLException.class::isInstance);
    }
}
