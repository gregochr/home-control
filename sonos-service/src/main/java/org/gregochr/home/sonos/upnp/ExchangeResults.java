package org.gregochr.home.sonos.upnp;

import java.nio.charset.StandardCharsets;

import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.http.FailureKind;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;

/** Turns what an HTTP exchange came to into a {@link CallResult}. */
final class ExchangeResults {

    private static final int HTTP_UNAUTHORIZED = 401;
    private static final int HTTP_FORBIDDEN = 403;

    /** Turns a status and a body into a result. */
    @FunctionalInterface
    interface Reader<T> {
        CallResult<T> read(int status, String body);
    }

    private ExchangeResults() {
    }

    /**
     * Tells whether an attempt failed because a pooled connection had gone stale: a reset before any response bytes.
     *
     * @param result what the attempt came to
     * @return true if repeating the call on a new connection is worth trying (for an idempotent call)
     */
    static boolean isStaleConnection(Exchange result) {
        return result instanceof Exchange.Failed failed && failed.kind() == FailureKind.RESET
            && !failed.responseStarted();
    }

    static <T> CallResult<T> interpret(Exchange result, Step step, boolean idempotent, boolean ownFirst,
                                       Reader<T> reader) {
        return switch (result) {
            case Exchange.Answered answered -> answered(answered, step, reader);
            case Exchange.TooLarge _ -> new CallResult.BadAnswer<>(step, BadReason.TOO_LARGE);
            case Exchange.TimedOut _ -> new CallResult.TimedOut<>(step, ownFirst);
            case Exchange.Failed failed -> failed(failed, step, idempotent);
        };
    }

    private static <T> CallResult<T> answered(Exchange.Answered answered, Step step, Reader<T> reader) {
        if (answered.status() == HTTP_UNAUTHORIZED || answered.status() == HTTP_FORBIDDEN) {
            return new CallResult.ApiDisabled<>(step);
        }
        return reader.read(answered.status(), new String(answered.body(), StandardCharsets.UTF_8));
    }

    private static <T> CallResult<T> failed(Exchange.Failed failed, Step step, boolean idempotent) {
        return switch (failed.kind()) {
            case CONNECT_REFUSED -> new CallResult.Unreachable<>(Reason.CONNECT_REFUSED, step);
            case NO_ROUTE -> new CallResult.Unreachable<>(Reason.NO_ROUTE, step);
            case RESET -> idempotent && !failed.responseStarted()
                ? new CallResult.Unreachable<>(Reason.RESET, step)
                : new CallResult.BadAnswer<>(step, BadReason.CONNECTION_RESET);
            case OTHER -> new CallResult.BadAnswer<>(step, BadReason.TRANSPORT_FAILURE);
        };
    }
}
