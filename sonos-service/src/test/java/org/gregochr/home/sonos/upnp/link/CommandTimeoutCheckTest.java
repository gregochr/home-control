package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.Test;

/**
 * A real command through the production wiring, ended by its own call deadline. The command takes its deadline
 * first and the client's own limit, of the same length, is taken after it, so the command's is strictly the earlier,
 * as it is in production: the ticker moves a nanosecond at every reading, so that holds here as surely as it does
 * there.
 */
class CommandTimeoutCheckTest {

    /** The call limit of both the command and the client, short so that the held call ends soon. */
    private static final Duration LIMIT = Duration.ofSeconds(1);

    private final ManualClock clock = new ManualClock();
    private final AtomicLong readings = new AtomicLong();
    private final LongSupplier ticker = () -> clock.ticker().getAsLong() + readings.incrementAndGet();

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

    @Test
    void aCommandThatTimesOutAsksForACheckOfItsSpeaker() throws InterruptedException {
        try (LinkRig rig = new LinkRig(1);
             SpeakerClient client = new SpeakerClient(ticker, LIMIT, LIMIT, 1_000_000)) {
            PlayerHealth health = new PlayerHealth(rig.hub::statusChanged, ticker);
            health.track(rig.player(1));
            LinkedTransport transport = new LinkedTransport(new SonosCalls(client, rig.cache,
                new ZoneGroupStateParser(address -> true), new TransportStates()), health, rig.cache, rig.hub,
                key -> { }, () -> { }, Optional::empty, FakeIds::household, () -> new DeviceStatus(0, 0, 0, 0, false));
            new Recovery(transport, rig.cache, health, new Anchors(), rig.told, key -> { }, Runnable::run,
                new ManualScheduler(clock), new LinkClocks(clock, ticker), TestTimings.probing(LIMIT));
            HouseholdLocks locks = new HouseholdLocks();
            RoomStates states = new RoomStates(transport, nothing(), TestSettings.defaults(), locks.stateLock());
            transport.addListener(states);
            states.start();
            states.topologyChanged(rig.cache.current().orElseThrow());
            health.reachable(rig.player(1));
            rig.speaker(1).always("Play", new FakeSpeaker.Held(rig.speaker(1).gate(), new FakeSpeaker.Reset()));
            ResourceId room = SonosKinds.room(states.catalogue().roomOf(rig.player(1)).orElseThrow().key());

            Outcome.Executed outcome = new SonosExecutor(transport, states, locks, () -> { }).execute(
                new QueuedCommand(new TransportSpec(TransportSpec.Action.PLAY), new CommandId(UUID.randomUUID()),
                    room, clock.instant(), "test", 0L, ticker.getAsLong()),
                ExecutionContext.of(null, null, room, clock, ticker, LIMIT));

            assertThat(outcome.toString()).contains("DEVICE_TIMEOUT");
            // Only a check reads the mute; a play never does.
            assertThat(rig.speaker(1).requests()).extracting(FakeSpeaker.Recorded::soapAction)
                .anyMatch(action -> action.contains("#GetMute"));
        }
    }
}
