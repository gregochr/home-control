package org.gregochr.home.hue.command;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.hue.catalogue.HueAvailability;
import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueueDependencies;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.state.StateStore;

/**
 * The platform's real queues, running, with a hand-written executor that only records each command it is given and
 * succeeds. A test enqueues through {@link HueCommands}, waits for the command's outcome (a future, not a sleep) and
 * reads back exactly what the dispatcher built: the resource it queued on and the spec it made.
 */
final class CapturingQueues implements AutoCloseable {

    final HueRig rig;
    final CommandQueues queues;
    final HueCommands commands;
    final List<QueuedCommand> seen = new CopyOnWriteArrayList<>();

    CapturingQueues(HueRig rig) {
        this.rig = rig;
        StateStore store = new StateStore(HueKinds.SERVICE, rig.kit.clock(), rig.scheduler, UUID.randomUUID());
        this.queues = new CommandQueues(new QueueDependencies(store, rig.kit.clock(), rig.scheduler,
            (command, context) -> {
                seen.add(command);
                return new Outcome.Succeeded(false, null);
            }, new HueFamilyProjection(), new HueAvailability(rig.service), new LivenessRegistry(),
            Thread.ofVirtual().factory(), UUID::randomUUID));
        queues.register(HueKinds.HOME);
        for (Catalogue.Group group : rig.service.catalogue().orElseThrow().groups()) {
            queues.register(HueKinds.group(group.kind(), group.key()));
        }
        queues.start();
        this.commands = new HueCommands(rig.service, queues, window(rig), 5);
    }

    /** The ramp window the tests use: a start up to an hour ahead, a ramp up to four hours long. */
    static org.gregochr.home.platform.core.command.RampWindow window(HueRig rig) {
        return new org.gregochr.home.platform.core.command.RampWindow(rig.kit.clock(), Duration.ofHours(1),
            Duration.ofHours(4));
    }

    /** Waits for the command to be final, then returns what the executor was given for it. */
    QueuedCommand run(CommandId id) throws Exception {
        queues.outcomes().await(id, Duration.ofMinutes(5)).get(2, TimeUnit.MINUTES);
        return seen.stream().filter(command -> command.id().equals(id)).findFirst().orElseThrow();
    }

    /** The spec the executor was given for the command. */
    HueSpec spec(CommandId id) throws Exception {
        return (HueSpec) run(id).spec();
    }

    @Override
    public void close() {
        queues.shutdown(Duration.ofMillis(200));
    }
}
