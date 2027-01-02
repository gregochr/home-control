package org.gregochr.home.platform.client.follow;

import java.time.Instant;

/**
 * The caller's half of a followed stream. Its methods are never called concurrently (the follower holds its ordering
 * lock across each call), but they are not all called on one thread. A method that throws ends the connection, except
 * {@link #disconnected()}, whose failure is only logged. Nothing is called once {@link #disconnected()} has been,
 * until a new connection, and nothing after the follower is closed (but see {@link StreamLoop#close()} for a call that
 * is running then).
 */
@FunctionalInterface
public interface StreamHandler {

    /** What {@link #handle} returns when there is nothing to do afterwards. */
    Runnable NOTHING = () -> { };

    /**
     * Takes one event, in stream order: a snapshot, or an event of the current epoch with a higher {@code seq} than
     * the last one taken. The position moves only if this returns normally. It is called under the ordering lock, so
     * it must not wait for anything that waits for the follower.
     *
     * <p>A throw says one of two things. {@link UnusableEvent} means this event can <em>never</em> be taken: it is
     * skipped, {@link #unreadable()} is called, and the next connection starts from a snapshot. <em>Any other</em>
     * throw means "try again": the connection ends and the next one resumes from the last event that was taken, so
     * the same event is handed over again.
     *
     * <p>The follower does not judge an event's {@code ts}: it may be null, and what that means is the handler's to
     * say.
     *
     * <p>What it returns runs outside the lock, so it may run after {@link #disconnected()} has been called.
     *
     * @param event the event
     * @return what to run once the position has moved and the lock is released, such as telling listeners
     */
    Runnable handle(StreamEvent event);

    /**
     * The stream gave a sign of life that is not an event handed to {@link #handle}: a comment (the services'
     * heartbeat), or an event already taken. It means the stream is alive, not that the handler is caught up: a
     * resumed connection may still have events to replay. Not called before a connection that resumes from nothing
     * has had its first event.
     */
    default void heartbeat() {
    }

    /**
     * The service said, in a {@code :ts} comment (the one behind each heartbeat), that every event of it from before
     * {@code upTo} has been sent before that line, or replaced by a newer {@code state} event that has been. What came
     * on this connection ahead of the line has been handed to {@link #handle}: an event that is not taken ends the
     * connection, and no time follows it. This relies on comments standing between events, as the services' streams
     * write them. What happened before the connection's snapshot is in the snapshot only. An
     * event of the same millisecond may follow, and a clock set back gives later events earlier times. The time is the
     * service's own wall clock: compare it only with times of the same service. Not every service says it, and a
     * comment whose time cannot be read is not passed here. It is gated as {@link #heartbeat()} is, and that is called
     * for the same comment too.
     *
     * @param upTo the time the service gave
     */
    default void heardUpTo(Instant upTo) {
    }

    /** A connection that had opened is over, by itself or by a pause or close. Called on the loop's thread. */
    default void disconnected() {
    }

    /**
     * A payload could not be read, was over the size limit, or was thrown out as {@link UnusableEvent}: something of
     * the stream is lost, and the next connection starts from a snapshot.
     */
    default void unreadable() {
    }
}
