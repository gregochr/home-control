package org.gregochr.home.sonos.command;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.ResourceReads;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * The check a ramp's pause makes last, with the coordinator's lock held: no room the ramp tracks has been written by a
 * command newer than the ramp's base for it. A set-volume that lands after the end's own check, while the end waits for
 * the lock, cannot cancel a ramp past its commit point, so it writes, and the pause must not then go out.
 *
 * <p>Everything the check reads is found by {@link #of}, before the lock is taken (finding a queue takes the queues'
 * monitor), so the check itself waits for nothing: it reads the ramp's published view (for the base, which a rebase may
 * have moved, and for the marks), the applied log, and the ticker.
 */
final class RampOverrides {

    private RampOverrides() {
    }

    /**
     * Finds what the check reads (a blocking step) and returns the check.
     *
     * @param run the ramp's queue command
     * @param view the ramp as the end read it
     * @param markLifeNanos how long a nudge's mark counts
     * @return the check, which is true if a tracked member was written since the ramp's base for it
     */
    static BooleanSupplier of(Run run, RampView view, long markLifeNanos) {
        CommandLedger ledger = run.context().ledger();
        ResourceReads own = ledger.reads(run.context().resource());
        Map<ResourceId, ResourceReads> members = new HashMap<>();
        for (ResourceId member : view.bases().keySet()) {
            members.put(member, ledger.reads(member));
        }
        return () -> {
            RampView now = own.ramp().filter(installed -> installed.id().equals(view.id())).orElse(view);
            long at = run.context().ticker().getAsLong();
            // A member with a live nudge mark is the nudge's, as at a step: it is left alone and is no override.
            return members.entrySet().stream().anyMatch(member ->
                member.getValue().newerApplied(SonosKinds.VOLUME, now.base(member.getKey()))
                    && !now.liveMark(member.getKey(), at, markLifeNanos));
        };
    }
}
