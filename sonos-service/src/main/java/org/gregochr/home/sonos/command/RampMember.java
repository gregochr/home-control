package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * What a ramp point judges and records for one member, under that member's W (see {@link MemberWrite}). Everything
 * comes from the ramp's view read after every lock wait: a member that has a key is stale if a command accepted after
 * the ramp's base for it has written it since (an override, or a nudge's rebase, which the caller tells apart); a
 * member with no key has no ledger entry and is never stale. The level is the curve's at the moment the call is about
 * to go out for a step, or the ramp's target for an end, and the ramp is told it as the aim before the call.
 */
final class RampMember implements MemberWrite.Member {

    private final CommandLedger ledger;
    private final ResourceId ramp;
    private final RampView view;
    private final Optional<ResourceId> resource;
    private final double level;

    /**
     * Creates the judgement of one member.
     *
     * @param ledger the command ledger
     * @param ramp the ramp's own resource
     * @param view the ramp, read after every lock wait
     * @param resource the member's resource, empty for a member with no key
     * @param level the level to write: the curve's now for a step, the target for an end
     */
    RampMember(CommandLedger ledger, ResourceId ramp, RampView view, Optional<ResourceId> resource, double level) {
        this.ledger = ledger;
        this.ramp = ramp;
        this.view = view;
        this.resource = resource;
        this.level = level;
    }

    /** The level this member is (or would be) written at. */
    double level() {
        return level;
    }

    @Override
    public boolean stale() {
        return resource.isPresent()
            && ledger.newerApplied(resource.get(), SonosKinds.VOLUME, view.base(resource.get()));
    }

    @Override
    public int volume() {
        ledger.pointAimed(ramp, view.id(), level);
        return (int) Math.round(level);
    }

    @Override
    public void written(CallResult<Void> call) {
        if (!(call instanceof CallResult.Failure<Void>)) {
            resource.ifPresent(room -> ledger.recordApplied(room, SonosKinds.VOLUME, view.base(room)));
        }
    }
}
