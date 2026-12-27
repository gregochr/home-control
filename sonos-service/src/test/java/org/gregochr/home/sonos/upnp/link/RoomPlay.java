package org.gregochr.home.sonos.upnp.link;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.TestSettings;

/** Runs a play command for the first room of a link rig through the production executor. */
final class RoomPlay {

    private RoomPlay() {
    }

    private static DeviceReports nothing() {
        return new DeviceReports() {
            @Override
            public void register(ResourceId resource) {
                // Nothing reads the store here.
            }

            @Override
            public void report(ResourceId resource, ReportsOnline reported) {
                // Nothing reads the store here.
            }

            @Override
            public void occurrence(ResourceId resource, Object data) {
                // Nothing reads the store here.
            }
        };
    }

    static Outcome.Executed play(LinkRig rig, LinkedTransport transport, Clock clock, LongSupplier ticker,
                                 Duration limit) throws InterruptedException {
        HouseholdLocks locks = new HouseholdLocks();
        RoomStates states = new RoomStates(transport, nothing(), TestSettings.defaults(), locks.stateLock());
        transport.addListener(states);
        states.start();
        states.topologyChanged(rig.cache.current().orElseThrow());
        ResourceId room = SonosKinds.room(states.catalogue().roomOf(rig.player(1)).orElseThrow().key());
        return new SonosExecutor(transport, states, locks, () -> { }).execute(
            new QueuedCommand(new TransportSpec(TransportSpec.Action.PLAY), new CommandId(UUID.randomUUID()),
                room, clock.instant(), "test", 0L, ticker.getAsLong()),
            ExecutionContext.of(null, null, room, clock, ticker, limit));
    }
}
