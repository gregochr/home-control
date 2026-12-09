package org.gregochr.home.deck.companion;

/** Maps Companion's HTTP status to a {@link PushResult} (STEP-5 5b, "Results"). */
public final class PushResults {

    private static final int OK_FIRST = 200;
    private static final int OK_LAST = 299;
    private static final int NOT_FOUND = 404;
    private static final int CLIENT_ERROR_FIRST = 400;
    private static final int CLIENT_ERROR_LAST = 499;

    private PushResults() {
    }

    /**
     * Reads a status. A 2xx is taken, 404 means the variable is missing, any other 4xx is a problem with this
     * variable, and everything else (a 5xx, a redirect, a status that is none of these) means Companion is not
     * answering as it should.
     *
     * @param status the HTTP status
     * @return the result
     */
    public static PushResult of(int status) {
        if (status >= OK_FIRST && status <= OK_LAST) {
            return new PushResult.Ok(status);
        }
        if (status == NOT_FOUND) {
            return new PushResult.Missing();
        }
        if (status >= CLIENT_ERROR_FIRST && status <= CLIENT_ERROR_LAST) {
            return new PushResult.Rejected(status);
        }
        return new PushResult.Down("status-" + status);
    }
}
