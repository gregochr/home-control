package org.gregochr.home.hue.command;

import java.util.Optional;

import org.gregochr.home.hue.bridge.BridgeClient;
import org.gregochr.home.hue.bridge.BridgeHealth;
import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.CatalogueService;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampPoint;

/**
 * Runs a command against the bridge (STEP-3, "Commands and controllers"). Each command is exactly one bridge call,
 * which takes one group-class slot at the limiter inside {@link BridgeClient}; only all-off does anything first
 * (see {@link AllOffRunner}), and a snapshot restore makes one light-class call per light
 * (see {@link SnapshotCommands}). A brightness step may make none: down on a group that is off does nothing, and a
 * group with no dimmable lights refuses it (STEP-10).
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

    private final CatalogueService catalogue;
    private final GroupCalls calls;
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
        this.catalogue = catalogue;
        BridgeOutcomes outcomes = new BridgeOutcomes(health, refreshCache);
        this.calls = new GroupCalls(client, outcomes, catalogue);
        this.allOff = new AllOffRunner(client, outcomes);
        this.snapshots = new SnapshotCommands(client, outcomes, catalogue);
        this.rampStarter = new HueRampStarter(maxRamps);
        this.rampPoints = new HueRampPoints(client, outcomes, pacer);
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) throws InterruptedException {
        Optional<Catalogue> current = catalogue.catalogue();
        if (current.isEmpty()) {
            return GroupCalls.gone();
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
            return GroupCalls.gone();
        }
        if (spec instanceof RampSpec ramp) {
            return rampStarter.start(ramp, context, current.get());
        }
        return lighting(command, spec, group.get(), current.get(), context);
    }

    private Outcome.Executed lighting(QueuedCommand command, HueSpec spec, Catalogue.Group group, Catalogue current,
            ExecutionContext context) throws InterruptedException {
        Optional<Outcome.Executed> nothing = calls.withoutCall(spec, group, context);
        if (nothing.isPresent()) {
            return nothing.get();
        }
        RampOverrides.cancelOverlapping(command, context, current);
        if (snapshots.handles(spec)) {
            return snapshots.run(command, context, current, group);
        }
        return calls.run(spec, group, current, context);
    }
}
