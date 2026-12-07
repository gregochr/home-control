package org.gregochr.home.hue.command;

import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;

import tools.jackson.databind.JsonNode;

/**
 * Runs a command against the bridge (STEP-3, "Commands and controllers"). Each command is exactly one bridge call,
 * which takes one group-class slot at the limiter inside {@link BridgeClient}; only all-off does anything first
 * (see {@link AllOffRunner}), and a snapshot restore makes one light-class call per light
 * (see {@link RestoreRunner}).
 *
 * <p>When a command runs it checks that its group, and a recalled scene, are still in the current catalogue: if the
 * group was deleted or renamed away after the command was accepted, it fails {@code unknown-resource}. After a
 * success it clears the settling values of every group that overlaps the one it changed, because their state
 * changes too (PLAN 6.2).
 *
 * <p>The queues are supplied lazily because they are built from this executor.
 */
public final class HueExecutor implements CommandExecutor {

    private final BridgeClient client;
    private final CatalogueService catalogue;
    private final Supplier<CommandQueues> queues;
    private final BridgeOutcomes outcomes;
    private final AllOffRunner allOff;
    private final SnapshotRunner snapshot;
    private final RestoreRunner restore;

    /**
     * Creates the executor.
     *
     * @param client the bridge client
     * @param health told the result of every call
     * @param catalogue the current catalogue
     * @param queues the service's queues, for sweeping, awaiting and clearing settling
     * @param refreshCache starts a reconciliation when the bridge says a resource the cache holds is gone
     */
    public HueExecutor(BridgeClient client, BridgeHealth health, CatalogueService catalogue,
            Supplier<CommandQueues> queues, Runnable refreshCache) {
        this.client = client;
        this.catalogue = catalogue;
        this.queues = queues;
        this.outcomes = new BridgeOutcomes(health, refreshCache);
        this.allOff = new AllOffRunner(client, outcomes, queues);
        this.snapshot = new SnapshotRunner(client, outcomes, catalogue);
        this.restore = new RestoreRunner(client, outcomes, catalogue, queues);
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        HueSpec spec = (HueSpec) command.spec();
        Optional<Catalogue> current = catalogue.catalogue();
        if (current.isEmpty()) {
            return gone();
        }
        if (spec instanceof AllOffSpec allOffSpec) {
            return allOff.run(command.id(), allOffSpec, context, current.get());
        }
        Optional<Catalogue.Group> group = current.get().group(context.resource());
        if (group.isEmpty()) {
            return gone();
        }
        if (spec instanceof RecallSpec recall) {
            return recall(recall, group.get(), current.get(), context);
        }
        if (spec instanceof SnapshotSpec) {
            return snapshot.run(context, group.get());
        }
        if (spec instanceof RestoreSpec restoreSpec) {
            return restore.run(command, restoreSpec, context, current.get(), group.get());
        }
        if (group.get().groupedLightId() == null) {
            return new Outcome.Failed(new Problem(ProblemType.DEVICE_ERROR, "Device error",
                "The bridge has no grouped light for this group", Map.of()));
        }
        return finish(client.putGroupedLight(group.get().groupedLightId(), PutBodies.groupedLight(spec,
            context.target()), context.deadline()), current.get(), context.resource());
    }

    private Outcome.Executed recall(RecallSpec spec, Catalogue.Group group, Catalogue current,
            ExecutionContext context) throws InterruptedException {
        Optional<Catalogue.SceneEntry> scene = current.scene(spec.scene());
        if (scene.isEmpty() || !scene.get().group().equals(group.resource())) {
            return gone();
        }
        return finish(client.recallScene(scene.get().hueId(), PutBodies.recall(spec), context.deadline()), current,
            context.resource());
    }

    private Outcome.Executed finish(BridgeResult<JsonNode> result, Catalogue current, ResourceId resource) {
        Outcome.Executed outcome = outcomes.settle(result);
        if (outcome instanceof Outcome.Succeeded) {
            CommandQueues commandQueues = queues.get();
            current.overlap().of(resource).forEach(commandQueues::clearSettling);
        }
        return outcome;
    }

    private static Outcome.Executed gone() {
        return new Outcome.Failed(HueProblems.unknown("The group or scene is no longer on the bridge"));
    }
}
