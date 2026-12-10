package org.gregochr.home.thermostat.command;

import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.thermostat.device.ThermostatDevice;
import org.gregochr.home.thermostat.zone.ThermostatProblems;

import java.util.Map;

/** Runs commands against the thermostat. Each is one device call. */
public final class ThermostatExecutor implements CommandExecutor {

    private final ThermostatDevice device;

    /**
     * Creates the executor.
     *
     * @param device the device
     */
    public ThermostatExecutor(ThermostatDevice device) {
        this.device = device;
    }

    @Override
    public Outcome.Executed execute(QueuedCommand command, ExecutionContext context) {
        if (!device.online()) {
            return new Outcome.Failed(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline",
                "The thermostat went offline", Map.of()));
        }
        String zone = context.resource().key().value();
        boolean found = switch ((ThermostatSpec) command.spec()) {
            case SetpointSpec spec -> device.setSetpoint(zone, spec.setpointC(), spec.ramp());
            case ModeSpec spec -> device.setMode(zone, spec.mode());
            case BoostSpec spec -> device.boost(zone, spec.setpointC(), spec.length());
        };
        return found ? new Outcome.Succeeded(false, null) : new Outcome.Failed(ThermostatProblems.unknown());
    }
}
