package org.gregochr.home.admin.read;

import java.util.Objects;
import java.util.function.Function;

/**
 * What one read of a service gave: the value, or the reason there is none. A page shows a banner for a
 * {@link Missing} and is still a 200, so a read never throws for a service that is down, slow or sends rubbish.
 *
 * @param <T> what a successful read holds
 */
public sealed interface Read<T> permits Read.Got, Read.Missing {

    /** The reason of a read that timed out. */
    String TIMEOUT = "timeout";

    /** The reason of a read that could not reach the service (refused, reset, or closed with no answer). */
    String UNREACHABLE = "unreachable";

    /** The reason of a read whose body passed the cap. */
    String TOO_LARGE = "too-large";

    /** The reason of a read whose body was not the JSON the reader expected. */
    String BAD_JSON = "bad-json";

    /**
     * A read that worked.
     *
     * @param value what was read
     * @param <T> its type
     */
    record Got<T>(T value) implements Read<T> {

        /**
         * Checks the value.
         *
         * @throws NullPointerException if the value is null
         */
        public Got {
            Objects.requireNonNull(value, "value");
        }
    }

    /**
     * A read that did not.
     *
     * @param why one of {@link #UNREACHABLE}, {@link #TIMEOUT}, {@link #TOO_LARGE}, {@link #BAD_JSON},
     *     {@code status <n>} or, for a read that names them, {@code problem <slug>}; never a body or an address
     * @param <T> the type the read would have held
     */
    record Missing<T>(String why) implements Read<T> {

        /**
         * Checks the reason.
         *
         * @throws NullPointerException if the reason is null
         */
        public Missing {
            Objects.requireNonNull(why, "why");
        }
    }

    /**
     * Gives the reason of a read that ended in an HTTP status other than the one expected.
     *
     * @param status the status
     * @return the reason, {@code status <n>}
     */
    static String statusWhy(int status) {
        return "status " + status;
    }

    /**
     * Carries on with a read that worked and stays missing, for the same reason, for one that did not.
     *
     * @param next what to make of the value
     * @param <R> the next type
     * @return what {@code next} made, or this read's reason
     */
    default <R> Read<R> flatMap(Function<? super T, Read<R>> next) {
        return switch (this) {
            case Got<T> got -> next.apply(got.value());
            case Missing<T> missing -> new Missing<>(missing.why());
        };
    }
}
