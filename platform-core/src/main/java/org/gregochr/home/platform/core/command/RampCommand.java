package org.gregochr.home.platform.core.command;

/**
 * A command that starts a ramp (STEP-9 2.9). The queue knows these by this interface: it keeps them as pending from
 * enqueue until they install or end, so a ramp is cancellable from the moment it is accepted, and it answers a
 * second post of the same key and body with the first command's ID.
 *
 * <p>Its {@link #family()} is required: the ramp's own family decides what overrides it.
 */
public interface RampCommand extends CommandSpec {

    /**
     * Returns the client's idempotency key, scoped to the resource.
     *
     * @return the key
     */
    String rampKey();

    /**
     * Returns the normalised body, so a re-post of one key is told apart from a changed body. Equal bodies give equal
     * fingerprints.
     *
     * @return the fingerprint
     */
    String fingerprint();
}
