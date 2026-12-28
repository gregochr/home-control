package org.gregochr.home.deck.follow;

/**
 * The caller's half of a followed stream. Its methods are never called concurrently (the follower holds its ordering
 * lock across each call), but they are not all called on one thread. A method that throws ends the connection, except
 * {@link #disconnected()}, whose failure is only logged.
 */
@FunctionalInterface
public interface StreamHandler {

    /** What {@link #handle} returns when there is nothing to do afterwards. */
    Runnable NOTHING = () -> { };

    /**
     * Takes one event, in stream order: a snapshot, or an event of the current epoch with a higher {@code seq} than
     * the last one taken. The position moves only if this returns normally; if it throws, the connection ends and the
     * next one resumes from the last event that was taken, so the event is handed over again. It is called under the
     * ordering lock, so it must not wait for anything that waits for the follower.
     *
     * @param event the event
     * @return what to run once the position has moved and the lock is released, such as telling listeners
     */
    Runnable handle(StreamEvent event);

    /**
     * The stream gave a sign of life that is not an event handed to {@link #handle}: a comment (the services'
     * heartbeat), or an event already taken. Not called before a connection that resumes from nothing has had its
     * first event.
     */
    default void heartbeat() {
    }

    /** A connection that had opened is over, by itself or by a pause or close. Called on the loop's thread. */
    default void disconnected() {
    }

    /** A payload could not be read, or was over the size limit; the next connection starts from a snapshot. */
    default void unreadable() {
    }
}
