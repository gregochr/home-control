package org.gregochr.home.platform.web.problem;

import java.util.Map;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/**
 * Turns a {@link Problem} into an HTTP response: the status the type fixes, the {@code application/problem+json}
 * content type set explicitly (so it holds even when the caller asked for {@code text/event-stream}), and
 * {@code Retry-After} on 429 and 503.
 */
public final class ProblemResponses {

    /** The {@code Retry-After} for {@code queue-full} and {@code rate-limited}, in seconds. */
    public static final int RETRY_SOON_SECONDS = 1;

    /** The {@code Retry-After} for every other 503, in seconds. */
    public static final int RETRY_LATER_SECONDS = 5;

    private ProblemResponses() {
    }

    /**
     * Builds the response for a problem.
     *
     * @param problem the problem
     * @return the response, whose body is the RFC 9457 JSON
     */
    public static ResponseEntity<Object> entity(Problem problem) {
        return ResponseEntity.status(problem.status()).headers(headers(problem.type()))
            .body(EventCodec.ProblemWire.of(problem));
    }

    /**
     * Builds the headers every problem response carries.
     *
     * @param type the problem's type
     * @return the content type, and {@code Retry-After} where the status calls for it
     */
    public static HttpHeaders headers(ProblemType type) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PROBLEM_JSON);
        int retryAfter = retryAfterSeconds(type);
        if (retryAfter > 0) {
            headers.set(HttpHeaders.RETRY_AFTER, Integer.toString(retryAfter));
        }
        return headers;
    }

    /**
     * Returns how long a client should wait before retrying a problem.
     *
     * @param type the problem's type
     * @return 1 for {@code queue-full} and {@code rate-limited}, 5 for every other 503, and 0 for the rest
     */
    public static int retryAfterSeconds(ProblemType type) {
        if (type == ProblemType.QUEUE_FULL || type == ProblemType.RATE_LIMITED) {
            return RETRY_SOON_SECONDS;
        }
        return type.status() == HttpStatus.SERVICE_UNAVAILABLE.value() ? RETRY_LATER_SECONDS : 0;
    }

    /**
     * Describes a failure the framework found, such as an unknown path or a wrong method, as one of our problem
     * types. Statuses we have no type for become {@code invalid-request} (4xx) or {@code internal} (5xx). A 429 and
     * a 503 keep their status.
     *
     * @param status the HTTP status the framework chose
     * @param detail what the framework said, which carries no stack trace; ignored for a 5xx
     * @return the problem
     */
    public static Problem framework(int status, String detail) {
        return switch (status) {
            case 404 -> problem(ProblemType.NOT_FOUND, "Not found", detail);
            case 405 -> problem(ProblemType.METHOD_NOT_ALLOWED, "Method not allowed", detail);
            case 406 -> problem(ProblemType.NOT_ACCEPTABLE, "Not acceptable", detail);
            case 413 -> problem(ProblemType.PAYLOAD_TOO_LARGE, "Payload too large", detail);
            case 415 -> problem(ProblemType.UNSUPPORTED_MEDIA_TYPE, "Unsupported media type", detail);
            case 429 -> problem(ProblemType.QUEUE_FULL, "Too many requests", detail);
            case 503 -> problem(ProblemType.SHUTTING_DOWN, "Service unavailable", detail);
            default -> status >= HttpStatus.INTERNAL_SERVER_ERROR.value()
                ? internal()
                : problem(ProblemType.INVALID_REQUEST, "Invalid request", detail);
        };
    }

    /**
     * Describes an unexpected failure. The detail never carries an exception message or a stack trace.
     *
     * @return the problem
     */
    public static Problem internal() {
        return problem(ProblemType.INTERNAL, "Internal error", "The request failed unexpectedly");
    }

    private static Problem problem(ProblemType type, String title, String detail) {
        return new Problem(type, title, detail, Map.of());
    }
}
