package org.gregochr.home.platform.core.command;

import java.util.Optional;

/**
 * The reads of one registered resource that take no lock of any kind: no queue lock, and no monitor. They are what a
 * caller's <em>final checks</em> use, the ones made after its last wait and immediately before it sends something that
 * cannot be taken back. Finding the resource's queue is the blocking step, because the queues' registry is a monitor,
 * so it is done once, before the checks, by {@link CommandLedger#reads}; the object this returns holds what it found,
 * and nothing it reads waits for anything.
 *
 * <p>The answers are as of the read, and a caller that needs them to stay true must not wait between the read and its
 * send.
 */
public interface ResourceReads {

    /**
     * The ramp installed on the resource, as last published.
     *
     * @return the ramp, or empty
     */
    Optional<RampView> ramp();

    /**
     * Tells whether the resource has a ramp accepted and not over: installed, or its command queued or resolving. A
     * caller that would disturb the device uses it, as a ramp that is about to start reads what it finds. It reads
     * the queue's published view, which holds a ramp command from before its enqueue returns until the ramp is over.
     *
     * @return true if it has one
     */
    boolean rampAccepted();

    /**
     * Tells whether a command accepted after {@code sequence} has already applied something of the family to the
     * resource (one read of a concurrent map).
     *
     * @param family the family
     * @param sequence the acceptance sequence the caller's own writes are compared against
     * @return true if a newer command applied
     */
    boolean newerApplied(CommandFamily family, long sequence);
}
