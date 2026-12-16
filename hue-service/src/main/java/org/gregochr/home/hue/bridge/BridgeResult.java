package org.gregochr.home.hue.bridge;

import java.util.List;

/**
 * What a bridge call came to (PLAN 6.2). No call is reduced to a boolean: the executor in step 3b maps each case
 * to an outcome.
 *
 * @param <T> the type of a successful body
 */
public sealed interface BridgeResult<T> {

    /** Whether the call was not made at all, because its body supplier declined to send anything. */
    default boolean wasDeclined() {
        return false;
    }

    /**
     * Why the bridge could not be reached.
     */
    enum Reason {

        /** The connection was refused. */
        CONNECT_REFUSED,

        /** There is no route to the bridge, or the connect timed out. */
        NO_ROUTE,

        /** The TLS handshake failed: the certificate did not verify, or the pin did not match. */
        TLS,

        /** The connection was reset, or reached its end before any response bytes. */
        RESET,

        /** The bridge answered 503, as it does while it starts. */
        BOOTING
    }

    /**
     * Where a call ran out of time.
     */
    enum Stage {

        /** Waiting for its turn at the limiter. */
        LIMITER,

        /** Waiting for the bridge's answer. */
        REQUEST
    }

    /**
     * A 2xx answer with no errors.
     *
     * @param body the successful body
     * @param <T> the type of the body
     */
    record Ok<T>(T body) implements BridgeResult<T> {
    }

    /**
     * The bridge reported errors: any non-empty {@code errors[]} whatever the status, or a 4xx or 5xx without
     * one. The descriptions are the bridge's own text and must go through {@code DeviceText} before they enter
     * a problem.
     *
     * @param status the HTTP status, or 0 when there was none
     * @param descriptions the bridge's error descriptions, possibly empty
     * @param <T> the type of a successful body
     */
    record BridgeErrors<T>(int status, List<String> descriptions) implements BridgeResult<T> {

        /**
         * Copies the descriptions.
         *
         * @param status the HTTP status
         * @param descriptions the descriptions
         */
        public BridgeErrors {
            descriptions = List.copyOf(descriptions);
        }
    }

    /**
     * The bridge answered 429 and the retry budget ran out.
     *
     * @param <T> the type of a successful body
     */
    record RateLimited<T>() implements BridgeResult<T> {
    }

    /**
     * The bridge could not be reached.
     *
     * @param reason why
     * @param <T> the type of a successful body
     */
    record Unreachable<T>(Reason reason) implements BridgeResult<T> {
    }

    /**
     * The call ran out of time.
     *
     * @param stage where it was waiting
     * @param ownDeadline true when the call's own full request deadline passed; false when a nearly expired
     *     command deadline cut it short (such a timeout says nothing about the bridge)
     * @param <T> the type of a successful body
     */
    record TimedOut<T>(Stage stage, boolean ownDeadline) implements BridgeResult<T> {
    }

    /**
     * The call was not made: the caller's body supplier, asked once the call had its turn at the limiter, declined to
     * send anything (a ramp point that found the bridge's ramp budget taken). It says nothing about the bridge.
     *
     * @param <T> the type of a successful body
     */
    record Declined<T>() implements BridgeResult<T> {

        @Override
        public boolean wasDeclined() {
            return true;
        }
    }
}
