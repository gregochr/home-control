package org.gregochr.home.platform.core.state;

import java.util.Objects;
import java.util.function.Function;

/**
 * A member of a reported state before the state is built (ADR-0045): what the state shows for it, and whether the
 * service stands by that. The value is shown either way, so losing sight of a source never changes what a client that
 * does not read {@code unknown} is sent. A service starts with every member unknown.
 *
 * @param said whether the service stands by the value now
 * @param value what the state shows: the value, the last one heard, or null for none
 * @param <T> the value's type
 */
public record Known<T>(boolean said, T value) {

    /**
     * A member the service knows.
     *
     * @param value its value, or null for none
     * @param <T> the value's type
     * @return it
     */
    public static <T> Known<T> of(T value) {
        return new Known<>(true, value);
    }

    /**
     * A member the service does not know, with nothing to show.
     *
     * @param <T> the value's type
     * @return it
     */
    public static <T> Known<T> unknown() {
        return new Known<>(false, null);
    }

    /**
     * A member worked out from this one, stood by only if this is.
     *
     * @param work what is made of a value; none stays none
     * @param <R> the result's type
     * @return the result
     */
    public <R> Known<R> map(Function<? super T, ? extends R> work) {
        return new Known<>(said, value == null ? null : work.apply(value));
    }

    /**
     * This member, stood by only if something else it needs holds too. What it shows does not change.
     *
     * @param met whether it does
     * @return this member, or the same value marked unknown
     */
    public Known<T> onlyIf(boolean met) {
        return met ? this : new Known<>(false, value);
    }

    /**
     * Whether this member is known to be this: stood by, and equal. A decision asks this; a value alone is only what
     * is shown, and may be a placeholder or what was last heard.
     *
     * @param expected the value asked about
     * @return true if it is said and equal
     */
    public boolean isKnown(T expected) {
        return said && Objects.equals(value, expected);
    }

    /**
     * What the state shows for this member.
     *
     * @param placeholder what it shows with no value
     * @return the value, or the placeholder
     */
    public T orElse(T placeholder) {
        return value == null ? placeholder : value;
    }
}
