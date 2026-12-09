package org.gregochr.home.sonos.testing;

import java.time.Clock;
import java.util.Optional;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;

/** A fake speaker and the calls aimed at it, for tests of {@link SonosCalls}. Player one lives on the speaker. */
public final class CallsHarness implements AutoCloseable {

    /** The player the fake speaker stands for. */
    public static final PlayerId PLAYER = FakeIds.player(1);

    private final Clock clock = Clock.systemUTC();
    private final FakeSpeaker speaker = FakeSpeaker.start();
    private final SpeakerClient client = new SpeakerClient(clock, Ticker.system(), TestPatience.NETWORK,
        TestPatience.NETWORK, 1_000_000);
    private final SonosCalls calls = new SonosCalls(client,
        player -> player.equals(PLAYER) ? Optional.of(speaker.address()) : Optional.empty(),
        new ZoneGroupStateParser(SpeakerEndpointPolicy.production()), new TransportStates());

    public FakeSpeaker speaker() {
        return speaker;
    }

    public SonosCalls calls() {
        return calls;
    }

    /** A deadline far enough away not to matter. */
    public Deadline later() {
        return Deadline.after(Ticker.system(), TestPatience.NETWORK);
    }

    @Override
    public void close() {
        client.close();
        speaker.close();
    }
}
