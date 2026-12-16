package org.gregochr.home.hue.command;

import org.gregochr.home.hue.catalogue.Catalogue;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampView;

/** How many Hue ramps are running: a lock-free read of each group's published ramp. */
final class ActiveRamps {

    private ActiveRamps() {
    }

    /**
     * Counts the installed ramps on the rooms and zones, leaving one group out.
     *
     * @param ledger the queues' ledger, which publishes each ramp
     * @param catalogue the current catalogue
     * @param except a group whose ramp does not count (the one a new ramp replaces), or null for none
     * @return the number of ramps
     */
    static int count(CommandLedger ledger, Catalogue catalogue, ResourceId except) {
        return (int) catalogue.groups().stream().map(Catalogue.Group::resource)
            .filter(group -> !group.equals(except)).filter(group -> ledger.ramp(group).isPresent()).count();
    }

    /**
     * Counts the ramps that are making calls now, which share the bridge's one call a second. A ramp that is
     * scheduled for later is installed, and counts against the ramp limit, but takes no slot yet, so it must not
     * slow the ramps that are running. A ramp whose start has come counts even while it is still {@code SCHEDULED},
     * waiting for the pacer to let its first call through, or the others would take its slot for one more step.
     *
     * @param ledger the queues' ledger, which publishes each ramp
     * @param catalogue the current catalogue
     * @param nowTick the time now, on the queues' ticker
     * @return the number of ramps past {@code SCHEDULED} or due to start
     */
    static int running(CommandLedger ledger, Catalogue catalogue, long nowTick) {
        return (int) catalogue.groups().stream().map(Catalogue.Group::resource)
            .flatMap(group -> ledger.ramp(group).stream())
            .filter(ramp -> ramp.phase() != RampView.Phase.SCHEDULED || ramp.startTick() - nowTick <= 0).count();
    }
}
