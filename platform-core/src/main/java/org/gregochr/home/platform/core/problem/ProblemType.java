package org.gregochr.home.platform.core.problem;

/**
 * Every kind of problem a device service reports, each with the slug that ends its {@code type} URI and the HTTP
 * status it maps to (docs/PLAN.md section 3.1).
 */
public enum ProblemType {
    /** An unknown room, zone or scene. */
    UNKNOWN_RESOURCE("unknown-resource", 404),
    /** An unknown path, or an unknown, expired or malformed command ID. */
    NOT_FOUND("not-found", 404),
    /** A request that fails validation. */
    INVALID_REQUEST("invalid-request", 400),
    /** A method the path does not accept. */
    METHOD_NOT_ALLOWED("method-not-allowed", 405),
    /** An {@code Accept} header nothing can satisfy. */
    NOT_ACCEPTABLE("not-acceptable", 406),
    /** A request body in a media type the path does not accept. */
    UNSUPPORTED_MEDIA_TYPE("unsupported-media-type", 415),
    /** A request that carries an {@code Origin} header. */
    FORBIDDEN_ORIGIN("forbidden-origin", 403),
    /** A request the current state of the device cannot honour. */
    CONFLICT("conflict", 409),
    /** A command dropped as stale, reported only under {@code Prefer: wait}. */
    STALE("stale", 409),
    /** A resource's command queue is full. */
    QUEUE_FULL("queue-full", 429),
    /** The device is known to be offline. */
    DEVICE_OFFLINE("device-offline", 503),
    /** An outside source a service asks, such as Apple's search, gave no usable answer or is not set up. */
    SOURCE_UNAVAILABLE("source-unavailable", 503),
    /** The device's API is switched off. */
    API_DISABLED("api-disabled", 503),
    /** The device kept answering that it is rate limited. */
    RATE_LIMITED("rate-limited", 503),
    /** The service is already doing as much of a kind of work as it allows (the art fetches). */
    BUSY("busy", 503),
    /** A command arriving after shutdown has started. */
    SHUTTING_DOWN("shutting-down", 503),
    /** The 33rd event subscriber. */
    SUBSCRIBER_LIMIT("subscriber-limit", 503),
    /** A request body over the size limit. */
    PAYLOAD_TOO_LARGE("payload-too-large", 413),
    /** A device answered with an error the service could not turn into anything more specific. */
    DEVICE_ERROR("device-error", 502),
    /** A device did not answer in time. */
    DEVICE_TIMEOUT("device-timeout", 504),
    /** An executor bug. The detail never carries a stack trace or an exception message. */
    INTERNAL("internal", 500);

    /** The start of every problem {@code type} URI. It resolves nowhere, which RFC 9457 allows. */
    public static final String URI_PREFIX = "urn:home-control:problem:";

    private final String slug;
    private final int status;

    ProblemType(String slug, int status) {
        this.slug = slug;
        this.status = status;
    }

    /**
     * Returns the slug that ends the type URI.
     *
     * @return for example {@code queue-full}
     */
    public String slug() {
        return slug;
    }

    /**
     * Returns the HTTP status for this problem.
     *
     * @return the status code
     */
    public int status() {
        return status;
    }

    /**
     * Returns the problem's {@code type} URI.
     *
     * @return {@code urn:home-control:problem:<slug>}
     */
    public String uri() {
        return URI_PREFIX + slug;
    }
}
