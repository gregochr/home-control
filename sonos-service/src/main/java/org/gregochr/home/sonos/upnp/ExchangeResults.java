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

    /** One attempt at an exchange. */
    @FunctionalInterface
    interface Attempt {
        Exchange run() throws InterruptedException;
    }

    private ExchangeResults() {
    }

    /**
     * Makes the exchange, and once more after a stale connection if the call is idempotent, and turns the last
     * attempt into a result. If a repeat could not reach the speaker (refused or no route), the call is in doubt, not
     * undelivered: the attempt that went stale may have been written and applied, so the result says the connection
     * was reset, as it would if the repeat had been reset too.
     *
     * @param attempt makes one attempt
     * @param step the step the call is
     * @param idempotent whether the action may be repeated
     * @param ownFirst whether the call's own limit, and not the command's deadline, bounds it
     * @param reader reads an answer
     * @param <T> what a success carries
     * @return the result
     * @throws InterruptedException if an attempt is interrupted
     */
    static <T> CallResult<T> resolve(Attempt attempt, Step step, boolean idempotent, boolean ownFirst,
                                     Reader<T> reader) throws InterruptedException {
        Exchange result = attempt.run();
        boolean repeated = false;
        if (idempotent && isStaleConnection(result)) {
            result = attempt.run();
            repeated = true;
        }
        CallResult<T> interpreted = interpret(result, step, idempotent, ownFirst, reader);
        return repeated && interpreted instanceof CallResult.Unreachable<T> unreachable
            && unreachable.reason() != Reason.RESET ? new CallResult.Unreachable<>(Reason.RESET, step) : interpreted;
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
