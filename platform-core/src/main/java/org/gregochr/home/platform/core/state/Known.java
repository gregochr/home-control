package org.gregochr.home.platform.core.state;

import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * A member of a reported state before the state is built (ADR-0045): either said, with a value that may be null for
 * none, or unknown. A service starts with every member unknown; only a successful read or event that answers that
 * member makes it said, and a member worked out from several is said only when all it needs are.
 *
 * @param said whether the service knows it
 * @param value what it is; always null while unknown
 * @param <T> the value's type
 */
public record Known<T>(boolean said, T value) {

    /**
     * Checks that an unknown member has no value.
     *
     * @throws IllegalArgumentException if it has one
     */
    public Known {
        if (!said && value != null) {
            throw new IllegalArgumentException("An unknown member has no value");
        }
    }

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
     * A member the service does not know.
     *
     * @param <T> the value's type
     * @return it
     */
    public static <T> Known<T> unknown() {
        return new Known<>(false, null);
    }

    /**
     * A member worked out from this one. None stays none, and unknown stays unknown.
     *
     * @param work what is made of a value
     * @param <R> the result's type
     * @return the result
     */
    public <R> Known<R> map(Function<? super T, ? extends R> work) {
        if (!said) {
            return unknown();
        }
        return of(value == null ? null : work.apply(value));
    }

    /**
     * This member if something else it needs is also known.
     *
     * @param met whether it is
     * @return this member, or unknown
     */
    public Known<T> onlyIf(boolean met) {
        return met ? this : unknown();
    }

    /**
     * A member worked out from two, said only when both are.
     *
     * @param first one
     * @param second the other
     * @param work what is made of their values, either of which may be null for none
     * @param <A> the first type
     * @param <B> the second type
     * @param <R> the result's type
     * @return the result
     */
    public static <A, B, R> Known<R> both(Known<A> first, Known<B> second, BiFunction<? super A, ? super B, R> work) {
        return first.said && second.said ? of(work.apply(first.value, second.value)) : unknown();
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
