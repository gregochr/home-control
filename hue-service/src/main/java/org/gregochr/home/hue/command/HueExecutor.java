package org.gregochr.home.hue.command;

import java.util.Optional;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.bridge.BridgeResult;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.hue.catalogue.HueProblems;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;

import tools.jackson.databind.JsonNode;

/**
 * Runs a command against the bridge (STEP-3, "Commands and controllers"). Each command is exactly one bridge call,
 * which takes one group-class slot at the limiter inside {@link BridgeClient}; only all-off does anything first
 * (see {@link AllOffRunner}), and a snapshot restore makes one light-class call per light
 * (see {@link SnapshotCommands}).
 *
 * <p>When a command runs it checks that its group, and a recalled scene, are still in the current catalogue: if the
 * group was deleted or renamed away after the command was accepted, it fails {@code unknown-resource}. After a
 * success it clears the settling values of every group that overlaps the one it changed, because their state
 * changes too (PLAN 6.2).
 *
 * <p>The executor holds no queues: what it asks of them (sweeping, awaiting, clearing settling) it reaches through
 * the {@link ExecutionContext#ledger() ledger} of each command's context.
 */
public final class HueExecutor implements CommandExecutor {

    private final BridgeClient client;
    private final CatalogueService catalogue;
    private final BridgeOutcomes outcomes;
    private final AllOffRunner allOff;
    private final SnapshotCommands snapshots;
    private final HueRampStarter rampStarter;
    private final HueRampPoints rampPoints;

    /** The most Hue ramps that run at once when nothing says otherwise. */
    public static final int DEFAULT_MAX_RAMPS = 8;

    /**
     * Creates the executor with the default ramp limit and a private ramp budget (for a service that never ramps, and
     * for tests that do not look at ramps).
     *
     * @param client the bridge client
     * @param health told the result of every call
     * @param catalogue the current catalogue
     * @param refreshCache starts a reconciliation when the bridge says a resource the cache holds is gone
     */
    public HueExecutor(BridgeClient client, BridgeHealth health, CatalogueService catalogue,
            Runnable refreshCache) {
        this(client, health, catalogue, refreshCache, new HueRampPacer(client.limiter()), DEFAULT_MAX_RAMPS);
    }

    /**
     * Creates the executor.
     *
     * @param client the bridge client
     * @param health told the result of every call
     * @param catalogue the current catalogue
     * @param refreshCache starts a reconciliation when the bridge says a resource the cache holds is gone
     * @param pacer the bridge-wide budget of ramp calls, which the runner also reads
     * @param maxRamps the most ramps that run at once
     */
    public HueExecutor(BridgeClient client, BridgeHealth health, CatalogueService catalogue,
            Runnable refreshCache, HueRampPacer pacer, int maxRamps) {
        this.client = client;
        this.catalogue = catalogue;
        this.outcomes = new BridgeOutcomes(health, refreshCache);
        this.allOff = new AllOffRunner(client, outcomes);
        this.snapshots = new SnapshotCommands(client, outcomes, catalogue);
        this.rampStarter = new HueRampStarter(maxRamps);
        this.rampPoints = new HueRampPoints(client, outcomes, pacer);
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        Optional<Catalogue> current = catalogue.catalogue();
        if (current.isEmpty()) {
            return gone();
        }
        if (command.spec() instanceof RampPoint) {
            return rampPoints.run(command, context, current.get());
        }
        HueSpec spec = (HueSpec) command.spec();
        if (spec instanceof AllOffSpec allOffSpec) {
            return allOff.run(command.id(), command.sequence(), allOffSpec, context, current.get());
        }
        Optional<Catalogue.Group> group = current.get().group(context.resource());
        if (group.isEmpty()) {
            return gone();
        }
        if (spec instanceof RampSpec ramp) {
            return rampStarter.start(ramp, context, current.get());
        }
        return lighting(command, spec, group.get(), current.get(), context);
    }

    private Outcome.Executed lighting(QueuedCommand command, HueSpec spec, Catalogue.Group group, Catalogue current,
            ExecutionContext context) throws InterruptedException {
        RampOverrides.cancelOverlapping(command, context, current);
        if (spec instanceof RecallSpec recall) {
            return recall(recall, group, current, context);
        }
        if (snapshots.handles(spec)) {
            return snapshots.run(command, context, current, group);
        }
        if (group.groupedLightId() == null) {
            return gone();
        }
        long since = outcomes.mark();
        return finish(client.putGroupedLight(group.groupedLightId(), PutBodies.groupedLight(spec, context.target()),
            context.runDeadline()), since, current, context);
    }

    private Outcome.Executed recall(RecallSpec spec, Catalogue.Group group, Catalogue current,
            ExecutionContext context) throws InterruptedException {
        Optional<Catalogue.SceneEntry> scene = current.scene(spec.scene());
        if (scene.isEmpty() || !scene.get().group().equals(group.resource())) {
            return gone();
        }
        long since = outcomes.mark();
        return finish(client.recallScene(scene.get().hueId(), PutBodies.recall(spec), context.runDeadline()), since,
            current, context);
    }

    private Outcome.Executed finish(BridgeResult<JsonNode> result, long since, Catalogue current,
            ExecutionContext context) {
        Outcome.Executed outcome = outcomes.settle(result, since);
        if (outcome instanceof Outcome.Succeeded) {
            current.overlap().of(context.resource()).forEach(context.ledger()::clearSettling);
        }
        return outcome;
    }

    private static Outcome.Executed gone() {
        return new Outcome.Failed(HueProblems.unknown("The group or scene is no longer on the bridge"));
    }
}
