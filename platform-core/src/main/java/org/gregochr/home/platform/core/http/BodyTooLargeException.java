package org.gregochr.home.platform.core.http;

import java.io.IOException;

/** A response body passed the cap. The status is the one the headers carried. */
public final class BodyTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final long limit;

    /**
     * Creates the failure.
     *
     * @param status the status the response headers carried
     * @param limit the cap, in bytes
     */
    public BodyTooLargeException(int status, long limit) {
        super("The response body is over " + limit + " bytes");
        this.status = status;
        this.limit = limit;
    }

    /**
     * Returns the status.
     *
     * @return the status the response headers carried
     */
    public int status() {
        return status;
    }

    /**
     * Returns the cap.
     *
     * @return the cap, in bytes
     */
    public long limit() {
        return limit;
    }
}
