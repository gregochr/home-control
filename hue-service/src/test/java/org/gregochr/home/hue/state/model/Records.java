package org.gregochr.home.hue.state.model;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.List;

/** Reads a published state by its members' names, so that one model reads every kind of it. */
final class Records {

    private Records() {
    }

    static Object component(Record record, String name) {
        for (RecordComponent component : record.getClass().getRecordComponents()) {
            if (component.getName().equals(name)) {
                try {
                    return component.getAccessor().invoke(record);
                } catch (IllegalAccessException | InvocationTargetException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return null;
    }

    static List<String> members(Record record) {
        return java.util.Arrays.stream(record.getClass().getRecordComponents()).map(RecordComponent::getName)
            .toList();
    }

    static List<String> unknownOf(Record record) {
        Object unknown = component(record, "unknown");
        if (unknown == null) {
            return List.of();
        }
        @SuppressWarnings("unchecked")
        List<String> names = (List<String>) component((Record) unknown, "names");
        return names;
    }
}
