package org.gregochr.home.platform.core.command;

import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;

/**
 * A projection over reported state that is a {@code Map<String, Object>} of family name to value. What counts as
 * "settled" can be replaced by the test.
 */
final class MapProjection implements FamilyProjection {

    private volatile BiPredicate<Object, Object> settledBy = Objects::equals;

    private volatile Runnable onRead = () -> { };

    /** Runs something on every read of the reported state, which the queue makes while publishing under its lock. */
    void onRead(Runnable hook) {
        this.onRead = hook;
    }

    void settledBy(BiPredicate<Object, Object> rule) {
        this.settledBy = rule;
    }

    @Override
    public Object reported(Object reportedState, CommandFamily family) {
        onRead.run();
        if (reportedState instanceof Lamp lamp) {
            return lamp.lighting();
        }
        return reportedState instanceof Map<?, ?> map ? map.get(family.name()) : null;
    }

    @Override
    public boolean settledBy(CommandFamily family, Object settling, Object reported) {
        return settledBy.test(settling, reported);
    }
}
