package org.gregochr.home.platform.core.state;

import java.io.IOException;

/**
 * Where a {@link Subscriber} delivers its events: in the Spring starter, an {@code SseEmitter}. Delivery runs on
 * the subscriber's own sender thread, one call at a time, so an implementation needs no locking of its own.
 */
public interface SubscriberSink {

    /**
     * Delivers one event. It may block; a subscriber blocked here for 30 s is closed.
     *
     * @param event the event
     * @throws IOException if the client is gone
     */
    void send(Event event) throws IOException;

    /**
     * Delivers a heartbeat, such as an SSE comment line.
     *
     * @throws IOException if the client is gone
     */
    void sendHeartbeat() throws IOException;

    /**
     * Closes the stream. It runs once, on a separate thread, after the subscriber's slot has been released,
     * because closing can block behind a stalled write.
     */
    void close();
}
