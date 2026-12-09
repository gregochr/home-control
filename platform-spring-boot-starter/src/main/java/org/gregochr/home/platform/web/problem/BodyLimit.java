package org.gregochr.home.platform.web.problem;

/**
 * The size limit on a request body, kept here so the filter that enforces it and the problem mapping that reports it
 * agree without either package using the other.
 */
public final class BodyLimit {

    /** The largest request body accepted, in bytes: 16 KB. */
    public static final long BYTES = 16L * 1024;

    private BodyLimit() {
    }
}
