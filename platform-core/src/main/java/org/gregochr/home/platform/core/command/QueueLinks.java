package org.gregochr.home.platform.core.command;

import java.util.function.LongSupplier;

/**
 * What the owning {@link CommandQueues} hands each of its queues: the source of acceptance sequences, shared by every
 * queue so that two commands anywhere are ordered, and the ledger a running command reaches through its context.
 *
 * @param sequence the next acceptance sequence
 * @param ledger what a running command may ask of the queues
 * @param ramps what the queues know of the ramp runner
 */
record QueueLinks(LongSupplier sequence, CommandLedger ledger, RampLink ramps) {
}
