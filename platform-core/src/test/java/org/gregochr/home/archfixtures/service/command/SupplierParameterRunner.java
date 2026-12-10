package org.gregochr.home.archfixtures.service.command;

import java.util.function.Supplier;

import org.gregochr.home.platform.core.command.CommandQueues;

/** A runner that takes the queues only as a type argument of a method parameter. */
public final class SupplierParameterRunner {

    /**
     * The forbidden dependency, behind a generic type.
     *
     * @param queues the queues
     */
    public void use(Supplier<CommandQueues> queues) {
        queues.get();
    }
}
