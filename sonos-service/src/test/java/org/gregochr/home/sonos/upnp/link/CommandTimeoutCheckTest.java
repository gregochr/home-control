package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.Test;

/**
 * A real command through the production wiring, ended by its own call deadline: the only short limit here. The
 * client's limit and the check's are {@link TestPatience#SOCKET}, so the check the timeout asks for is answered
 * however slow the machine is.
 */
class CommandTimeoutCheckTest {

    /** The call limit of the command, short so that the held call ends soon. */
    private static final Duration LIMIT = Duration.ofSeconds(1);

    @Test
    void aCommandThatTimesOutAsksForACheckOfItsSpeaker() throws InterruptedException {
        try (LinkRig rig = new LinkRig(1);
             SpeakerClient client = new SpeakerClient(rig.ticker, TestPatience.SOCKET, TestPatience.SOCKET,
                 1_000_000)) {
            PlayerHealth health = new PlayerHealth(rig.hub::statusChanged, rig.ticker);
            health.track(rig.player(1));
            LinkedTransport transport = new LinkedTransport(new SonosCalls(client, rig.cache,
                new ZoneGroupStateParser(address -> true), new TransportStates()), health, rig.cache, rig.hub,
                key -> { }, () -> { }, Optional::empty, FakeIds::household, () -> new DeviceStatus(0, 0, 0, 0, false));
            new Recovery(transport, rig.cache, health, new Anchors(), rig.told, key -> { }, Runnable::run,
                new ManualScheduler(rig.clock), rig.clocks, TestTimings.probing(TestPatience.SOCKET));
            health.reachable(rig.player(1), health.mark(rig.player(1)));
            rig.speaker(1).always("Play", new FakeSpeaker.Held(rig.speaker(1).gate(), new FakeSpeaker.Reset()));

            Outcome.Executed outcome = RoomPlay.play(rig, transport, rig.clock, rig.ticker, LIMIT);

            assertThat(outcome.toString()).contains("DEVICE_TIMEOUT");
            // Only a check reads the mute; a play never does.
            assertThat(rig.speaker(1).requests()).extracting(FakeSpeaker.Recorded::soapAction)
                .anyMatch(action -> action.contains("#GetMute"));
        }
    }
}
