package org.gregochr.home.history.store;

/**
 * The store could not do something; nothing of it was kept. The message holds the trouble and, for a database error,
 * its class and code only, so it is safe to log.
 */
public final class StoreException extends Exception {

    private static final long serialVersionUID = 1L;

    private final Trouble trouble;

    StoreException(Trouble trouble, String detail) {
        super("history store: " + trouble.wire() + " (" + detail + ")");
        this.trouble = trouble;
    }

    /**
     * What the caller can act on.
     *
     * @return the trouble
     */
    public Trouble trouble() {
        return trouble;
    }
}
