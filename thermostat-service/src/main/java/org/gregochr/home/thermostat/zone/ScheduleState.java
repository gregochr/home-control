package org.gregochr.home.thermostat.zone;

import java.util.List;

/**
 * A zone's weekly schedule, as reported. Read-only: the service has no command that changes it.
 *
 * @param entries the set-points in order
 */
public record ScheduleState(List<Entry> entries) {

    /**
     * One step of the schedule.
     *
     * @param days which days, such as {@code mon-fri}
     * @param time the local time, {@code HH:mm}
     * @param setpointC the setpoint from then on
     */
    public record Entry(String days, String time, double setpointC) {
    }

    /** Copies the list. */
    public ScheduleState {
        entries = List.copyOf(entries);
    }
}
