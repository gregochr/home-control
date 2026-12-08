package org.gregochr.home.deck.events;

/**
 * Told after each applied event that changed a mirror. It is called on the connection's thread, outside the
 * mirror's lock, and <strong>must not block</strong>: it computes what it needs and hands the work on.
 */
@FunctionalInterface
public interface MirrorListener {

    /**
     * A service's mirror changed.
     *
     * @param service the service whose mirror it is
     */
    void changed(ServiceName service);
}
