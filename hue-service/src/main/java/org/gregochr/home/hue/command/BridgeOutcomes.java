package org.gregochr.home.hue.command;

import java.util.Locale;
import java.util.Map;

import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.text.DeviceText;

import tools.jackson.databind.JsonNode;

/**
 * Turns what a bridge call came to into a command's outcome (STEP-3, "The executor"), after telling
 * {@link BridgeHealth} about it, since a command's result counts towards the bridge's online rules like any other.
 *
 * <p>A refused app key (401 or 403) is logged once per change of state by {@link BridgeHealth}, not here.
 *
 * <p>Nothing here puts an exception message, a header or the app key into a problem. The bridge's own error text
 * goes through {@link DeviceText}.
 */
final class BridgeOutcomes {

    /** The longest bridge error text shown in a problem's detail, in code points. */
    static final int DESCRIPTION_LENGTH = 200;

    private static final int NOT_FOUND = 404;
    private static final int BAD_REQUEST = 400;
    private static final int UNAUTHORIZED = 401;
    private static final int FORBIDDEN = 403;

    private final BridgeHealth health;
    private final Runnable refreshCache;

    /**
     * Creates the mapper.
     *
     * @param health told of every result
     * @param refreshCache what to do when the bridge says a resource the cache holds is gone
     */
    BridgeOutcomes(BridgeHealth health, Runnable refreshCache) {
        this.health = health;
        this.refreshCache = refreshCache;
    }

    /** Notes the health mark before a bridge call, to pass to {@link #settle} with its result. */
    long mark() {
        return health.mark();
    }

    /**
     * Tells the health rules the result, and maps it to an outcome.
     *
     * @param result what the call came to
     * @param since {@link #mark()} as it was before the call began: a result that arrives after the stream has
     *     caught up again, or been reconnected by the service, is not allowed to take the bridge offline
     */
    Outcome.Executed settle(BridgeResult<JsonNode> result, long since) {
        health.record(result, since);
        return switch (result) {
            case BridgeResult.Ok<JsonNode> _ -> new Outcome.Succeeded(false, null);
            case BridgeResult.BridgeErrors<JsonNode> errors -> failed(errors);
            case BridgeResult.RateLimited<JsonNode> _ -> failed(new Problem(ProblemType.RATE_LIMITED,
                "Rate limited", "The bridge kept answering that it is rate limited", Map.of()));
            case BridgeResult.Unreachable<JsonNode> unreachable -> failed(new Problem(ProblemType.DEVICE_OFFLINE,
                "Device offline", "The bridge could not be reached",
                Map.of("reason", unreachable.reason().name().toLowerCase(Locale.ROOT).replace('_', '-'))));
            case BridgeResult.TimedOut<JsonNode> timedOut -> failed(timedOut(timedOut));
            case BridgeResult.Declined<JsonNode> _ -> new Outcome.Succeeded(true, null);
        };
    }

    /** Starts the reconciliation a 404 starts: a command found that the cache holds something the bridge lacks. */
    void cacheIsStale() {
        refreshCache.run();
    }

    private static Problem timedOut(BridgeResult.TimedOut<JsonNode> timedOut) {
        Map<String, String> extensions = timedOut.stage() == BridgeResult.Stage.LIMITER
            ? Map.of("failedStep", "limiter") : Map.of();
        return new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout", "The bridge did not answer in time",
            extensions);
    }

    private Outcome.Executed failed(BridgeResult.BridgeErrors<JsonNode> errors) {
        return switch (errors.status()) {
            case NOT_FOUND -> {
                cacheIsStale();
                yield failed(HueProblems.unknown("The bridge no longer has this resource"));
            }
            case BAD_REQUEST -> failed(new Problem(ProblemType.INVALID_REQUEST, "Invalid request",
                "The bridge rejected the request" + described(errors), Map.of()));
            case UNAUTHORIZED, FORBIDDEN -> failed(new Problem(ProblemType.DEVICE_ERROR, "Device error",
                "The bridge refused the service's app key", Map.of()));
            default -> failed(new Problem(ProblemType.DEVICE_ERROR, "Device error",
                "The bridge answered with an error" + described(errors), Map.of()));
        };
    }

    private static String described(BridgeResult.BridgeErrors<JsonNode> errors) {
        if (errors.descriptions().isEmpty()) {
            return "";
        }
        return ": " + DeviceText.sanitize(String.join("; ", errors.descriptions()), DESCRIPTION_LENGTH);
    }

    private static Outcome.Executed failed(Problem problem) {
        return new Outcome.Failed(problem);
    }
}
