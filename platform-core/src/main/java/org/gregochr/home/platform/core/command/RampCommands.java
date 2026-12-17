package org.gregochr.home.platform.core.command;

import java.util.Objects;
import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;

/**
 * What a service's web layer asks of ramps besides posting one (which is {@link CommandQueues#enqueue}): cancelling
 * with {@code DELETE} and reading the ramp installed on a resource (STEP-9 2.9). Neither is a command: they skip the
 * offline and queue-full checks of intake,
 * because cancelling must work when the device is offline or the queue is full,
 * and neither makes a device call.
 */
public final class RampCommands {

    private RampCommands() {
    }

    /** What a {@code DELETE} did. */
    public sealed interface Cancellation {

        /**
         * A ramp was cancelled.
         *
         * @param status the final status of the newest ramp command it cancelled
         */
        record Cancelled(CommandStatus status) implements Cancellation {
        }

        /** There is no ramp, or none with that key: 404 {@code no-ramp}. */
        record NoRamp() implements Cancellation {
        }

        /**
         * The ramp is past its commit point, so it can no longer be cancelled and ends when the pause lands: 409
         * {@code ramp-ending}.
         *
         * @param ramp the ramp
         */
        record Ending(CommandId ramp) implements Cancellation {
        }
    }

    /**
     * Cancels the active, resolving or queued ramp of a resource. It is synchronous and makes no device call: a
     * device that glides is held where it is by a point the queue's worker issues.
     *
     * @param queues the service's queues
     * @param resource the resource
     * @param rampKey only the ramp with this key, or any ramp if null
     * @return what was done
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException {@code unknown-resource} (404), or
     *     {@code shutting-down} (503)
     */
    public static Cancellation cancel(CommandQueues queues, ResourceId resource, String rampKey) {
        Objects.requireNonNull(queues, "queues");
        if (!queues.accepting()) {
            throw Problems.shuttingDown();
        }
        ResourceQueue queue = queues.queueFor(resource).orElseThrow(() -> Problems.unknownResource(resource));
        return new RampOps(queue).delete(rampKey);
    }

    /**
     * Returns the ramp installed on a resource, as last published.
     *
     * @param queues the service's queues
     * @param resource the resource
     * @return the ramp, or empty if there is none
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException {@code unknown-resource} (404)
     */
    public static Optional<RampView> ramp(CommandQueues queues, ResourceId resource) {
        Objects.requireNonNull(queues, "queues");
        return queues.queueFor(resource).orElseThrow(() -> Problems.unknownResource(resource)).ramp();
    }
}
