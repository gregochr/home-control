package org.gregochr.home.platform.core.command;

import java.util.Optional;

/**
 * The rules every {@link CommandSpec} must keep. A breach is a bug in the service, so it fails loudly at enqueue.
 */
final class CommandInvariants {

    private CommandInvariants() {
    }

    static void check(CommandSpec spec) {
        Optional<CommandFamily> family = spec.family();
        if (spec instanceof RampCommand && family.isEmpty()) {
            throw new IllegalStateException("Ramp command '" + spec.name() + "' has no family, so it cannot be "
                + "cancelled by a command of its own family");
        }
        if (spec instanceof RampCommand && spec.staleAfter().isPresent()) {
            throw new IllegalStateException("Ramp command '" + spec.name() + "' must not go stale: a ramp is "
                + "cancelled or replaced, never dropped for age");
        }
        if (family.isPresent()) {
            if (spec.readsAtRunTime() && !spec.dependsOn().contains(family.get())) {
                throw new IllegalStateException("Command '" + spec.name() + "' reads state at run time, so it must "
                    + "depend on its own family " + family.get());
            }
            return;
        }
        Object probe = new Object();
        if (spec.desired(probe) != probe) {
            throw new IllegalStateException("Command '" + spec.name() + "' has no family, so desired() must "
                + "return its argument");
        }
    }
}
