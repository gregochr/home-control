package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A call that runs out of time, a long add included, only asks for a check: it never marks the speaker offline
 * itself. The ticker here moves 14.9 s at every reading, so a call with a limit of 15 s has 100 ms left of it when it
 * is sent.
 */
class LinkedTransportItemTest {

    private static final Duration LIMIT = Duration.ofSeconds(15);
    private static final Duration PER_READING = Duration.ofMillis(14_900);

    private final AtomicLong now = new AtomicLong();
    private final LongSupplier stepping = () -> now.getAndAdd(PER_READING.toNanos());

    private LinkRig rig;
    private SpeakerClient client;
    private LinkedTransport transport;

    @BeforeEach
    void start() {
        rig = new LinkRig(1);
        client = new SpeakerClient(stepping, TestPatience.SOCKET, LIMIT, 1_000_000);
        SonosCalls calls = new SonosCalls(client, rig.cache, new ZoneGroupStateParser(address -> true),
            new TransportStates());
        transport = new LinkedTransport(calls, rig.health, rig.cache, rig.hub, key -> { }, () -> { }, Optional::empty,
            () -> null, () -> null);
        rig.health.reachable(rig.player(1));
    }

    @AfterEach
    void stop() {
        client.close();
        rig.close();
    }

    private Deadline commandDeadline() {
        return Deadline.after(stepping, Duration.ofDays(1));
    }

    @Test
    void twoItemAddsThatRunOutOfTimeLeaveTheSpeakerOnline() {
        rig.speaker(1).always("AddURIToQueue",
            new FakeSpeaker.Held(rig.speaker(1).gate(), new FakeSpeaker.Reset()));
        ItemTarget item = new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "");

        for (int i = 0; i < 2; i++) {
            CallResult<Void> result = transport.playItem(rig.player(1), item, Deadlines.fixed(commandDeadline()),
                Deadlines.fixed(commandDeadline()));
            assertThat(result).isEqualTo(new CallResult.TimedOut<Void>(Step.ADD_TO_QUEUE));
        }

        assertThat(transport.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aSlowAddHasTheSpeakerCheckedAndOneThatAnswersStaysOnline() {
        new Recovery(rig.transport, rig.cache, rig.health, new Anchors(), rig.told, key -> { }, Runnable::run,
            new ManualScheduler(rig.clock), rig.clocks, TestTimings.normal());
        rig.speaker(1).always("AddURIToQueue",
            new FakeSpeaker.Held(rig.speaker(1).gate(), new FakeSpeaker.Reset()));
        ItemTarget item = new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "");

        assertThat(transport.playItem(rig.player(1), item, Deadlines.fixed(commandDeadline()),
            Deadlines.fixed(commandDeadline()))).isEqualTo(new CallResult.TimedOut<Void>(Step.ADD_TO_QUEUE));

        assertThat(rig.count("GetMute")).isOne();
        assertThat(transport.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void twoPausesThatRunOutOfTimeInTheSameWayLeaveTheSpeakerOnline() {
        rig.speaker(1).always("Pause", new FakeSpeaker.Held(rig.speaker(1).gate(), new FakeSpeaker.Reset()));

        for (int i = 0; i < 2; i++) {
            assertThat(transport.pause(rig.player(1), commandDeadline()))
                .isEqualTo(new CallResult.TimedOut<Void>(Step.PAUSE));
        }

        assertThat(transport.status(rig.player(1)).online()).isTrue();
    }

    /** The client's limit is one nanosecond: the add keeps its own 15 s, and the call after it times out. */
    @Test
    void anItemThatRunsOutOfTimeAfterItsAddLeavesTheSpeakerOnline() {
        rig.speaker(1).answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>1</FirstTrackNumberEnqueued><NumTracksAdded>1</NumTracksAdded>"));
        ItemTarget item = new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "");
        // On the client's own ticker.
        Deadlines later = Deadlines.fixed(Deadline.after(Ticker.system(), Duration.ofDays(1)));

        try (SpeakerClient quick = new SpeakerClient(Ticker.system(), TestPatience.SOCKET, Duration.ofNanos(1),
            1_000_000)) {
            LinkedTransport impatient = new LinkedTransport(new SonosCalls(quick, rig.cache,
                new ZoneGroupStateParser(address -> true), new TransportStates()), rig.health, rig.cache, rig.hub,
                key -> { }, () -> { }, Optional::empty, () -> null, () -> null);
            for (int i = 0; i < 2; i++) {
                assertThat(impatient.playItem(rig.player(1), item, later, later))
                    .isEqualTo(new CallResult.TimedOut<Void>(Step.SET_URI));
            }
        }

        assertThat(transport.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void anItemThatPlaysMarksTheSpeakerOnline() {
        FakeSpeaker speaker = rig.speaker(1);
        speaker.answer("AddURIToQueue", SoapAnswers.response("AddURIToQueue", "AVTransport",
            "<FirstTrackNumberEnqueued>1</FirstTrackNumberEnqueued><NumTracksAdded>1</NumTracksAdded>"));
        speaker.answer("SetAVTransportURI", Fixtures.text("soap/set-av-transport-uri-response.xml"));
        speaker.answer("Seek", Fixtures.text("soap/seek-response.xml"));
        rig.health.hardFailure(rig.player(1));
        ItemTarget item = new ItemTarget(new MusicItem(MusicItem.Provider.APPLE_MUSIC, MusicItem.Type.ALBUM, "1"), "");
        Deadlines later = Deadlines.fixed(rig.later());

        assertThat(rig.transport.playItem(rig.player(1), item, later, later))
            .isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(rig.transport.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aFavouritesPlayIsPassedOnAndItsFailureReturned() {
        rig.speaker(1).always("Browse", new FakeSpeaker.Reset());

        assertThat(rig.transport.playFavourite(rig.player(1), "FV:2/1", Deadlines.fixed(rig.later())))
            .isInstanceOf(CallResult.Failure.class);
        assertThat(rig.transport.playFavourite(rig.player(1), "FV:2/1",
            new RelaySource("x-test:own", "http://192.0.2.1:3401/relay/a"), Deadlines.fixed(rig.later())))
            .isInstanceOf(CallResult.Failure.class);
    }
}
