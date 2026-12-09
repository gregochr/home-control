package org.gregochr.home.deck.companion;

import java.util.Objects;

/**
 * What came of one {@code set} call to Companion (STEP-5 5b, "The pusher"). It carries a status or a failure kind
 * only, never the value that was sent.
 */
public sealed interface PushResult {

    /**
     * Companion took the value.
     *
     * @param status the 2xx status it answered with
     */
    record Ok(int status) implements PushResult {
    }

    /** Companion answered 404: the custom variable does not exist there. */
    record Missing() implements PushResult {
    }

    /**
     * Companion refused this one variable or value with another 4xx: a problem with the variable, not with
     * Companion.
     *
     * @param status the 4xx status
     */
    record Rejected(int status) implements PushResult {
    }

    /**
     * Companion is not answering properly: a 5xx, a refused or reset connection, a timeout, or any other failure of
     * the exchange.
     *
     * @param kind a short word for what happened, never a URL or a value
     */
    record Down(String kind) implements PushResult {

        /**
         * Checks the kind.
         *
         * @throws NullPointerException if it is null
         */
        public Down {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /**
     * The calling thread was interrupted (the adapter is stopping): nothing is known about what Companion holds,
     * and nothing is known about whether Companion is up, so it counts as neither an answer nor a failure.
     */
    record Interrupted() implements PushResult {
    }

    /**
     * Describes the result for the DEBUG log line {@code pushed <name> <status>}.
     *
     * @return the status, or {@code down:<kind>}
     */
    default String describe() {
        return switch (this) {
            case Ok ok -> Integer.toString(ok.status());
            case Missing missing -> "404";
            case Rejected rejected -> Integer.toString(rejected.status());
            case Down down -> "down:" + down.kind();
            case Interrupted interrupted -> "interrupted";
        };
    }
}
