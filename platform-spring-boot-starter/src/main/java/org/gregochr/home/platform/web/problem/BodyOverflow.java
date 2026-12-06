package org.gregochr.home.platform.web.problem;

import java.util.Map;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.web.filter.BodyLimitFilter;

/**
 * Recognises a request body that grew past the limit, however it surfaced: our own counting stream, or the
 * container, which refuses to parse a form posted past its own cap (set to the same 16 KB). The container's
 * exception is matched by name, so the starter stays independent of the servlet container.
 */
final class BodyOverflow {

    private static final String CONTAINER_FORM_OVERFLOW = "org.apache.tomcat.util.http.InvalidParameterException";

    private BodyOverflow() {
    }

    /**
     * Tells whether a failure, or anything it was caused by, is a body overflow.
     *
     * @param failure the failure, or null
     * @return true if the request body was over the limit
     */
    static boolean in(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof BodyLimitExceededException
                    || CONTAINER_FORM_OVERFLOW.equals(cause.getClass().getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Describes the overflow.
     *
     * @return 413 {@code payload-too-large}
     */
    static Problem problem() {
        return new Problem(ProblemType.PAYLOAD_TOO_LARGE, "Payload too large",
            "The request body is over " + BodyLimitFilter.LIMIT_BYTES + " bytes", Map.of());
    }
}
