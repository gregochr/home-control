package org.gregochr.home.hue.command;

import java.util.function.Supplier;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;

/** Runs the two commands that use a group's snapshot (PLAN 6.6): {@code snapshot} and {@code restore}. */
final class SnapshotCommands {

    private final SnapshotRunner snapshot;
    private final RestoreRunner restore;

    SnapshotCommands(BridgeClient client, BridgeOutcomes outcomes, CatalogueService catalogue,
            Supplier<CommandQueues> queues) {
        this.snapshot = new SnapshotRunner(client, outcomes, catalogue);
        this.restore = new RestoreRunner(client, outcomes, catalogue, queues);
    }

    /** Tells whether this is a command {@link #run} takes. */
    boolean handles(HueSpec spec) {
        return spec instanceof SnapshotSpec || spec instanceof RestoreSpec;
    }

    Outcome.Executed run(QueuedCommand command, ExecutionContext context, Catalogue current,
            Catalogue.Group group) throws InterruptedException {
        if (command.spec() instanceof RestoreSpec spec) {
            return restore.run(command, spec, context, current, group);
        }
        return snapshot.run(context, current, group);
    }
}
