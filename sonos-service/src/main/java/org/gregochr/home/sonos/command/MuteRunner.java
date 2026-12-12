package org.gregochr.home.sonos.command;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.MuteValue;

/**
 * Muting, unmuting and toggling one room. The call goes to the room's own player, the one a volume command writes,
 * and nothing else: no coordinator, no group, so no household lock is taken. The room's own queue is the only writer
 * of its mute and runs one command at a time in order, so there is nothing to order against, and no stale check
 * against a newer writer either. A toggle reads the speaker's mute and then writes the opposite inside the one run,
 * so a press is judged on what the speaker is doing when it runs, not on a report that may be behind.
 *
 * <p>The only check before the call is that the room's player is still in the topology the link holds; a player
 * that has left it ends the command as unknown, as it does for every other runner. Whether a fixed line-out player
 * refuses a mute is left to the speaker: a refusal becomes a failed outcome at {@code set-mute}.
 */
final class MuteRunner {

    private final SonosTransport transport;

    MuteRunner(SonosTransport transport) {
        this.transport = transport;
    }

    Outcome.Executed run(Run run, MuteSpec spec) {
        PlayerId player = run.room().player();
        boolean present = transport.topology().flatMap(topology -> topology.player(player)).isPresent();
        if (!present) {
            return DeviceOutcomes.gone();
        }
        return switch (spec.action()) {
            case MUTE -> write(run, player, true);
            case UNMUTE -> write(run, player, false);
            case TOGGLE -> toggle(run, player);
        };
    }

    private Outcome.Executed toggle(Run run, PlayerId player) {
        CallResult<Boolean> current = transport.mute(player, run.callDeadline());
        return switch (current) {
            case CallResult.Ok<Boolean> ok -> write(run, player, !ok.value());
            case CallResult.Failure<Boolean> failure -> DeviceOutcomes.failed(failure);
        };
    }

    private Outcome.Executed write(Run run, PlayerId player, boolean muted) {
        CallResult<Void> call = transport.setMute(player, muted, run.callDeadline());
        return call instanceof CallResult.Failure<Void> failure ? DeviceOutcomes.failed(failure)
            : new Outcome.Succeeded(false, new MuteValue(muted));
    }
}
