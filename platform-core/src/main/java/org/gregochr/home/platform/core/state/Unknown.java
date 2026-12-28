package org.gregochr.home.platform.core.state;

import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.annotation.JsonValue;

/**
 * The members of a reported state that the service does not know yet, sent as {@code reported.unknown} (ADR-0045).
 * <b>What a service does not know, it says; null means empty.</b> A member named here is not stood by: it shows
 * what it would without this member, which is the last value heard or a placeholder. Every other member is the
 * service's word. A state carries it as {@code @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown}, so it
 * is left out when nothing is unknown.
 *
 * @param names the members' names, sorted
 */
public record Unknown(@JsonValue List<String> names) {

    /** The member's own name, which can never be one of the names. */
    public static final String MEMBER = "unknown";

    /** Everything is known. */
    public static final Unknown NONE = new Unknown(List.of());

    /** Sorts the names and drops repeats. */
    public Unknown {
        names = names.stream().sorted().distinct().toList();
    }

    /**
     * The unknown members of a state, taken from the members it was built from, so the two cannot disagree.
     *
     * @param state the state's record
     * @param members a record of {@link Known} members named as the state's are
     * @return those not said, sorted
     * @throws IllegalArgumentException if one is not a member of the state, a component is not a {@link Known}, or
     *     a member that cannot be null is said to be none
     */
    public static Unknown from(Class<? extends Record> state, Record members) {
        return of(state, Arrays.stream(members.getClass().getRecordComponents())
            .filter(component -> !said(state, members, component))
            .map(RecordComponent::getName)
            .toList());
    }

    private static boolean said(Class<? extends Record> state, Record members, RecordComponent component) {
        try {
            if (component.getAccessor().invoke(members) instanceof Known<?> known) {
                if (known.said() && known.value() == null && primitive(state, component.getName())) {
                    throw new IllegalArgumentException("A member that cannot be null is said to be none: "
                        + component.getName());
                }
                return known.said();
            }
            throw new IllegalArgumentException("Not a Known member: " + component.getName());
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean primitive(Class<? extends Record> state, String name) {
        return Arrays.stream(state.getRecordComponents())
            .anyMatch(member -> member.getName().equals(name) && member.getType().isPrimitive());
    }

    /**
     * The unknown members of a state.
     *
     * @param state the state's record
     * @param names the members not known
     * @return them, sorted
     * @throws IllegalArgumentException if a name is not a member of the state
     */
    public static Unknown of(Class<? extends Record> state, Collection<String> names) {
        if (names.isEmpty()) {
            return NONE;
        }
        Set<String> members = Arrays.stream(state.getRecordComponents()).map(RecordComponent::getName)
            .collect(Collectors.toSet());
        for (String name : names) {
            if (MEMBER.equals(name) || !members.contains(name)) {
                throw new IllegalArgumentException("Not a member of " + state.getSimpleName() + ": " + name);
            }
        }
        return new Unknown(List.copyOf(names));
    }
}
