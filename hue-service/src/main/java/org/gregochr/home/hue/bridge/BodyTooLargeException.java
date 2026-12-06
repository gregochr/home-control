package org.gregochr.home.hue.bridge;

import java.io.IOException;

/** A response body passed the cap. The status is the one the headers carried. */
final class BodyTooLargeException extends IOException {

    private static final long serialVersionUID = 1L;

    private final int status;
    private final long limit;

    BodyTooLargeException(int status, long limit) {
        super("The response body is over " + limit + " bytes");
        this.status = status;
        this.limit = limit;
    }

    int status() {
        return status;
    }

    long limit() {
        return limit;
    }
}
