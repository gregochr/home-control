package org.gregochr.home.platform.client.follow;

/**
 * Thrown by {@link StreamHandler#handle} for an event it can <em>never</em> take, however often it is handed over. The
 * follower then gives the event up: it logs the skip, counts it, calls {@link StreamHandler#unreadable()} and
 * reconnects without a {@code Last-Event-ID}, for a fresh snapshot, at a growing, capped delay. The delay starts
 * again only when the stream is past the event and has then stayed caught up for 60 s with no further skip or
 * protocol error. Any other throw means "try again" instead. Its message is never logged.
 */
public class UnusableEvent extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what is wrong with the event
     */
    public UnusableEvent(String message) {
        super(message);
    }

    /**
     * Creates the exception from what failed.
     *
     * @param message what is wrong with the event
     * @param cause what failed
     */
    public UnusableEvent(String message, Throwable cause) {
        super(message, cause);
    }
}
