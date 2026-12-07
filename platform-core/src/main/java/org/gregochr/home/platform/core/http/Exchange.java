package org.gregochr.home.platform.core.http;

import java.net.http.HttpHeaders;
import java.util.Arrays;
import java.util.Objects;

/** The result of one attempt at an HTTP exchange (see {@link DeadlineExchange}). It never carries a retry. */
public sealed interface Exchange permits Exchange.Answered, Exchange.Unsuccessful {

    /** Any result but an answer: the body was too large, the exchange failed, or time ran out. */
    sealed interface Unsuccessful extends Exchange permits TooLarge, Failed, TimedOut {
    }

    /**
     * The peer answered and the whole body arrived within the cap.
     *
     * @param status the HTTP status
     * @param headers the response headers
     * @param body the body, possibly empty; copied in and out
     */
    record Answered(int status, HttpHeaders headers, byte[] body) implements Exchange {

        /**
         * Copies the body.
         *
         * @throws NullPointerException if the headers or the body is null
         */
        public Answered {
            Objects.requireNonNull(headers, "headers");
            body = Objects.requireNonNull(body, "body").clone();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Answered answered && status == answered.status
                && headers.equals(answered.headers) && Arrays.equals(body, answered.body);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, headers, Arrays.hashCode(body));
        }

        @Override
        public String toString() {
            return "Answered[status=" + status + ", bodyBytes=" + body.length + "]";
        }
    }

    /**
     * The body passed the cap and was cancelled.
     *
     * @param status the status the headers carried
     * @param limit the cap, in bytes
     */
    record TooLarge(int status, long limit) implements Unsuccessful {
    }

    /**
     * The exchange failed.
     *
     * @param kind what the failure meant
     * @param cause the failure as the HTTP client reported it, for a caller that classifies further
     * @param responseStarted whether the response headers had arrived, so a repeat could act twice
     */
    record Failed(FailureKind kind, Throwable cause, boolean responseStarted) implements Unsuccessful {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if the kind or the cause is null
         */
        public Failed {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(cause, "cause");
        }
    }

    /** The deadline passed, or the HTTP client's own timer did, before the exchange finished. */
    record TimedOut() implements Unsuccessful {
    }
}
