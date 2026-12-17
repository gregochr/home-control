package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.command.ResourceReads;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * What a ramp point judges and records for one member, under that member's W (see {@link MemberWrite}). Everything
 * comes from the ramp's view read after every lock wait: a member that has a key is stale if a command accepted after
 * the ramp's base for it has written it since (an override, or a nudge's rebase, which the caller tells apart); a
 * member with no key has no ledger entry and is never stale. The level is the curve's at the moment the call is about
 * to go out for a step, or the ramp's target for an end. The ramp is told the level as the aim first ({@link #aim},
 * which takes the ramp's queue lock and so is the blocking step, as is {@link #prepare}, which finds the lock-free
 * reads the checks use), and only then are the lock-free final checks made:
 * the point was not fenced and the ramp is still the installed one ({@link #gone}, read from the queue's published
 * view and a volatile flag), and no command has written the room since the ramp's base ({@link #stale}, read from the
 * applied log, a concurrent map, and the published view).
 */
final class RampMember implements MemberWrite.Member {

    private final CommandLedger ledger;
    private final RampPoint point;
    private final ResourceId ramp;
    private final RampView view;
    private final Optional<ResourceId> resource;
    private final double level;
    private ResourceReads rampReads;
    private ResourceReads memberReads;

    /**
     * Creates the judgement of one member.
     *
     * @param ledger the command ledger
     * @param point the point being written
     * @param ramp the ramp's own resource
     * @param view the ramp, read after every lock wait
     * @param resource the member's resource, empty for a member with no key
     * @param level the level to write: the curve's now for a step, the target for an end
     */
    RampMember(CommandLedger ledger, RampPoint point, ResourceId ramp, RampView view, Optional<ResourceId> resource,
               double level) {
        this.ledger = ledger;
        this.point = point;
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
    public void prepare() {
        rampReads = ledger.reads(ramp);
        memberReads = resource.map(ledger::reads).orElse(null);
    }

    @Override
    public void aim() {
        ledger.pointAimed(ramp, view.id(), level);
    }

    @Override
    public boolean gone() {
        return point.fenced() || rampReads.ramp().filter(installed -> installed.id().equals(view.id())).isEmpty();
    }

    @Override
    public boolean stale() {
        return memberReads != null
            && memberReads.newerApplied(SonosKinds.VOLUME, view.base(resource.orElseThrow()));
    }

    @Override
    public int volume() {
        return (int) Math.round(level);
    }

    @Override
    public void written(CallResult<Void> call) {
        if (!(call instanceof CallResult.Failure<Void>)) {
            resource.ifPresent(room -> ledger.recordApplied(room, SonosKinds.VOLUME, view.base(room)));
        }
    }
}
