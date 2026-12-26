package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.command.TransportSpec.Action;
import org.gregochr.home.sonos.testing.CheckedExecutor;
import org.gregochr.home.sonos.testing.SonosRig;

/** What the tests of a waiting pause share. */
final class PauseSteps {

    static final Duration FIVE = Duration.ofSeconds(5);
    static final Duration THIRTY = Duration.ofSeconds(30);
    static final Duration NANO = Duration.ofNanos(1);

    static String key(SonosRig rig, int player) {
        return rig.room(player).path().substring("rooms/".length());
    }

    static CommandId send(SonosRig rig, int player, Action action) {
        return rig.commands.transport(key(rig, player), action, SonosRig.CLIENT);
    }

    /** Holds the room's queue with a volume set, which is never stale, until released. */
    static CheckedExecutor.Parked busy(SonosRig rig, int player) throws InterruptedException {
        CheckedExecutor.Parked parked = rig.checks.parkNextOn(rig.room(player).path());
        rig.queues.enqueue(rig.room(player), new SetVolumeSpec(10, 60), SonosRig.CLIENT);
        parked.awaitEntered();
        return parked;
    }

    /** The command's own outcome, once final. An await alone would follow a superseded one to the later command. */
    static Outcome outcome(SonosRig rig, CommandId id) throws Exception {
        rig.await(id);
        // An await can answer before the queue has published that the command left it, so wait for that too.
        return own(rig, id);
    }

    /** The command's own outcome as soon as it has one, whether or not the command it names has finished. */
    static Outcome own(SonosRig rig, CommandId id) {
        Eventually.await("the command to be final",
            () -> rig.queues.status(id).orElseThrow().phase() == CommandStatus.Phase.FINAL);
        return rig.outcomeOf(id);
    }

    static List<String> transport(SonosRig rig) {
        return rig.sonos.calls().stream().filter(call -> call.startsWith("play(") || call.startsWith("pause(")
            || call.startsWith("next(") || call.startsWith("previous(") || call.startsWith("transportInfo("))
            .toList();
    }

    private PauseSteps() {
    }
}
