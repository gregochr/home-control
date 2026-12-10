package org.gregochr.home.archfixtures.service.command;

import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandQueues;

/** A runner that holds the queues only as a type argument of a field. */
public final class SupplierFieldRunner {

    /** The forbidden dependency, behind a generic type. */
    public Supplier<CommandQueues> queues;
}
