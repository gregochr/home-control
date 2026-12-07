package org.gregochr.home.sonos.device;

import java.util.Objects;
import java.util.function.Function;

/**
 * The result of one device call. A device failure is a result, never an exception, and every failure names the
 * {@link Step} it came at.
 *
 * @param <T> what a successful call returns
 */
public sealed interface CallResult<T> permits CallResult.Ok, CallResult.Failure {

    /**
     * The call worked.
     *
     * @param value what it returned; null for a call that returns nothing
     * @param <T> the value's type
     */
    record Ok<T>(T value) implements CallResult<T> {

        @Override
        public String toString() {
            return "Ok[type=" + (value == null ? "none" : value.getClass().getSimpleName()) + "]";
        }
    }

    /**
     * Any result but success.
     *
     * @param <T> the type a success would have had
     */
    sealed interface Failure<T> extends CallResult<T>
        permits Refused, Unreachable, TimedOut, ApiDisabled, BadAnswer {

        /**
         * The step the call failed at.
         *
         * @return the step
         */
        Step step();

        /**
         * The same failure as a result of another type.
         *
         * @param <R> the other type
         * @return an equal failure
         */
        <R> Failure<R> retype();
    }

    /**
     * The speaker answered with a UPnP fault.
     *
     * @param refusal what the fault means
     * @param code the UPnP error code
     * @param step the step it failed at
     * @param <T> the type a success would have had
     */
    record Refused<T>(Refusal refusal, int code, Step step) implements Failure<T> {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if the refusal or the step is null
         */
        public Refused {
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(step, "step");
        }

        @Override
        public <R> Failure<R> retype() {
            return new Refused<>(refusal, code, step);
        }
    }

    /**
     * The speaker could not be reached.
     *
     * @param reason why
     * @param step the step it failed at
     * @param <T> the type a success would have had
     */
    record Unreachable<T>(Reason reason, Step step) implements Failure<T> {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if a part is null
         */
        public Unreachable {
            Objects.requireNonNull(reason, "reason");
            Objects.requireNonNull(step, "step");
        }

        @Override
        public <R> Failure<R> retype() {
            return new Unreachable<>(reason, step);
        }
    }

    /**
     * The failure of a call that has no way to reach its player.
     *
     * @param step the step it failed at
     * @param <T> the type a success would have had
     * @return an unreachable result with the reason {@link Reason#NO_ROUTE}
     */
    static <T> CallResult<T> noRoute(Step step) {
        return new Unreachable<>(Reason.NO_ROUTE, step);
    }

    /**
     * Time ran out.
     *
     * @param step the step it failed at
     * @param ownDeadline true if the call's own limit passed first, false if the command's deadline did
     * @param <T> the type a success would have had
     */
    record TimedOut<T>(Step step, boolean ownDeadline) implements Failure<T> {

        /**
         * Checks the step.
         *
         * @throws NullPointerException if the step is null
         */
        public TimedOut {
            Objects.requireNonNull(step, "step");
        }

        @Override
        public <R> Failure<R> retype() {
            return new TimedOut<>(step, ownDeadline);
        }
    }

    /**
     * The speaker answered 401 or 403: its API is disabled or wants authentication.
     *
     * @param step the step it failed at
     * @param <T> the type a success would have had
     */
    record ApiDisabled<T>(Step step) implements Failure<T> {

        /**
         * Checks the step.
         *
         * @throws NullPointerException if the step is null
         */
        public ApiDisabled {
            Objects.requireNonNull(step, "step");
        }

        @Override
        public <R> Failure<R> retype() {
            return new ApiDisabled<>(step);
        }
    }

    /**
     * The answer was no use.
     *
     * @param step the step it failed at
     * @param reason why
     * @param <T> the type a success would have had
     */
    record BadAnswer<T>(Step step, BadReason reason) implements Failure<T> {

        /**
         * Checks the parts.
         *
         * @throws NullPointerException if a part is null
         */
        public BadAnswer {
            Objects.requireNonNull(step, "step");
            Objects.requireNonNull(reason, "reason");
        }

        @Override
        public <R> Failure<R> retype() {
            return new BadAnswer<>(step, reason);
        }
    }

    /**
     * Changes a success's value and leaves a failure as it is.
     *
     * @param function the change
     * @param <R> the new type
     * @return the changed result
     */
    default <R> CallResult<R> map(Function<? super T, ? extends R> function) {
        return switch (this) {
            case Ok<T> ok -> new Ok<>(function.apply(ok.value()));
            case Failure<T> failure -> failure.retype();
        };
    }

    /**
     * Follows a success with another result and leaves a failure as it is.
     *
     * @param function what to do with the value
     * @param <R> the new type
     * @return the other result, or this failure
     */
    default <R> CallResult<R> flatMap(Function<? super T, CallResult<R>> function) {
        return switch (this) {
            case Ok<T> ok -> function.apply(ok.value());
            case Failure<T> failure -> failure.retype();
        };
    }

    /**
     * A short name for the kind of result, for logs.
     *
     * @return {@code ok}, {@code refused}, {@code unreachable}, {@code timed-out}, {@code api-disabled} or
     *     {@code bad-answer}
     */
    default String kind() {
        return switch (this) {
            case Ok<T> _ -> "ok";
            case Refused<T> _ -> "refused";
            case Unreachable<T> _ -> "unreachable";
            case TimedOut<T> _ -> "timed-out";
            case ApiDisabled<T> _ -> "api-disabled";
            case BadAnswer<T> _ -> "bad-answer";
        };
    }
}
