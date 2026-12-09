package org.gregochr.home.platform.web.problem;

/**
 * A request body grew past the limit while a handler was reading it (a chunked body has no {@code Content-Length}
 * to check up front). The problem advice turns it into 413 {@code payload-too-large}.
 */
public class BodyLimitExceededException extends RuntimeException {

    /** The largest request body accepted, in bytes: 16 KB. */
    public static final long LIMIT_BYTES = 16L * 1024;

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param limit the limit in bytes
     */
    public BodyLimitExceededException(long limit) {
        super("The request body is over " + limit + " bytes");
    }
}
