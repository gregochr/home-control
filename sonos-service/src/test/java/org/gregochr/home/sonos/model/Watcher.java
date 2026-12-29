package org.gregochr.home.sonos.model;

import org.gregochr.home.sonos.evening.Evening.Step;

/** Told what happens in an evening, for a judge of its own; nothing it does changes the evening. */
interface Watcher {

    default void started(Stage stage) {
    }

    default void before(Step step) {
    }

    default void after(Step step) {
    }

    /** A load with Play the service sends of its own, as it goes out. */
    default void restore(int room, IdealService.Delivery delivery, boolean handBack) {
    }

    /** The service has read a room's speaker. */
    default void read(int room) {
    }

    default void second(boolean running) {
    }

    /** Whether a report that is lost has a read in its place, at once. */
    default boolean readsInPlace() {
        return false;
    }
}
