package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A real check against a fake speaker: what it makes of each answer. A silent call is one the speaker holds, so it
 * runs out the client's own limit; the clock is manual, so the spacing between checks is exact.
 */
class RecoveryCheckTest {

    /** The limit of a call: how long a silent check takes, and long enough for a loopback answer. */
    private static final Duration LIMIT = Duration.ofSeconds(1);
    private static final List<String> CHECK = List.of("GetTransportInfo", "GetVolume", "GetMute");

    private final LinkRig rig = new LinkRig(true, 1, 2);
    private final ManualScheduler scheduler = new ManualScheduler(rig.clock);
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
    private final SpeakerClient client = new SpeakerClient(rig.ticker, LIMIT, LIMIT, 1_000_000);
    private final AtomicInteger topologyTriggers = new AtomicInteger();
    private final List<LinkKey> requested = new CopyOnWriteArrayList<>();
    private LinkedTransport transport;
    private Recovery recovery;

    @BeforeEach
    void start() {
        SonosCalls calls = new SonosCalls(client, rig.cache, new ZoneGroupStateParser(address -> true),
            new TransportStates());
        transport = new LinkedTransport(calls, rig.health, rig.cache, rig.hub, key -> { },
            topologyTriggers::incrementAndGet, Optional::empty,
            () -> new HouseholdStatus(Discovery.NONE, HouseholdChoice.NONE_FOUND, List.of(), null, 0, false, false),
            () -> new DeviceStatus(0, 0, 0, 0, false));
        // Online before the checks are wired, so that no quick period starts.
        rig.health.reachable(rig.player(1));
        rig.health.reachable(rig.player(2));
        recovery = new Recovery(transport, rig.cache, rig.health, new Anchors(), rig.told, requested::add, pool,
            scheduler, rig.clocks, TestTimings.probing(LIMIT));
    }

    @AfterEach
    void stop() {
        recovery.stop();
        rig.close();
        pool.close();
        client.close();
    }

    private PlayerStatus one() {
        return rig.health.status(rig.player(1));
    }

    private void silent(String... actions) {
        FakeSpeaker speaker = rig.speaker(1);
        for (String action : actions) {
            speaker.always(action, new Held(speaker.gate(), new Answer(200, "")));
        }
    }

    private void allSilent() {
        silent(CHECK.toArray(String[]::new));
    }

    private long seen(String action) {
        return rig.speaker(1).requests().stream().filter(request -> request.soapAction().contains("#" + action + "\""))
            .count();
    }

    @Test
    void twoSilentChecksTenSecondsApartMarkThePlayerOfflineAndReadTheTopologyOnce() {
        allSilent();
        recovery.probe();
        assertThat(one().online()).isTrue();
        assertThat(topologyTriggers).hasValue(0);
        assertThat(seen("GetMute")).isEqualTo(1);
        scheduler.advance(Duration.ofSeconds(10));
        Eventually.await("the second check to end", () -> !one().online());
        Eventually.await("the topology to be asked for", () -> topologyTriggers.get() == 1);
        assertThat(rig.health.status(rig.player(2)).online()).isTrue();
    }

    @Test
    void theCheckOfASilentSpeakerDoesNotItselfAskForAnotherOnEachTimedOutCall() {
        silent("GetMute");
        recovery.probe();
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(seen("GetMute")).isEqualTo(1);
        assertThat(one().online()).isTrue();
    }

    @Test
    void aRefusedAnswerBesideTimeoutsBringsThePlayerOnline() {
        rig.health.hardFailure(rig.player(1));
        rig.speaker(1).fail("GetTransportInfo", 500, Fixtures.text("soap/fault-701.xml"));
        silent("GetVolume", "GetMute");
        recovery.probe();
        assertThat(one().online()).isTrue();
    }

    @Test
    void aBadAnswerBesideTimeoutsClearsACountedSilence() {
        allSilent();
        recovery.probe();
        rig.speaker(1).fail("GetTransportInfo", 500, "");
        scheduler.advance(Duration.ofSeconds(10));
        recovery.probe();
        allSilent();
        scheduler.advance(Duration.ofSeconds(10));
        recovery.probe();
        assertThat(one().online()).isTrue();
    }

    @Test
    void aBadAnswerBesideTimeoutsDoesNotBringAPlayerOnline() {
        rig.health.hardFailure(rig.player(1));
        rig.speaker(1).fail("GetTransportInfo", 500, "");
        silent("GetVolume", "GetMute");
        recovery.probe();
        assertThat(one().online()).isFalse();
    }

    @Test
    void anApiDisabledAnswerBesideTimeoutsIsNotedAndNotCountedAsSilence() {
        rig.speaker(1).fail("GetTransportInfo", 401, "");
        silent("GetVolume", "GetMute");
        recovery.probe();
        scheduler.advance(Duration.ofSeconds(10));
        recovery.probe();
        assertThat(one()).isEqualTo(new PlayerStatus(true, true));
    }

    @Test
    void aCheckOfAPlayerThatAppearsThatCannotReachItAsksForNoTopologyRead() {
        for (String action : CHECK) {
            rig.speaker(1).always(action, new Reset());
        }
        // Inline, so the whole check is over when the call returns.
        Recovery inline = new Recovery(transport, rig.cache, rig.health, new Anchors(), rig.told, requested::add,
            Runnable::run, scheduler, rig.clocks, TestTimings.probing(LIMIT));
        inline.probeNew(rig.player(1));
        assertThat(one().online()).isFalse();
        assertThat(topologyTriggers).hasValue(0);
        inline.stop();
    }

    @Test
    void theProbeThatCannotReachAPlayerAsksForOneTopologyRead() {
        for (String action : CHECK) {
            rig.speaker(1).always(action, new Reset());
        }
        recovery.probe();
        assertThat(topologyTriggers).hasValue(1);
    }

    @Test
    void theCheckOfAPlayerThatAppearsComparesWhatItFindsWithWhatTheListenersWereTold() {
        recovery.probeNew(rig.player(1));
        Eventually.await("the full reads to be asked for", () -> requested.contains(
            new LinkKey(rig.player(1), EventService.RENDERING_CONTROL)));
    }

    @Test
    void aCommandThatTimesOutAsksForACheckAndLeavesThePlayerOnline() {
        silent("Pause");
        CallResult<Void> result = transport.pause(rig.player(1), Deadline.after(rig.ticker, LIMIT));
        assertThat(result).isInstanceOf(CallResult.TimedOut.class);
        Eventually.await("the check", () -> seen("GetMute") == 1);
        assertThat(one().online()).isTrue();
    }

    @Test
    void aReadOfWhatIsPlayingThatTimesOutAsksForNothing() {
        silent("GetMediaInfo");
        transport.playing(rig.player(1), Deadlines.fixed(Deadline.after(rig.ticker, LIMIT)));
        assertThat(seen("GetMute")).isZero();
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void afterStopNothingIsChecked() {
        recovery.stop();
        rig.health.timedOut(rig.player(1));
        recovery.probe();
        recovery.probeNew(rig.player(1));
        assertThat(rig.speaker(1).requests()).isEmpty();
    }
}
