package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a probe that gets no answer does to player health, against fake speakers that never answer and a real clock.
 * The probe's deadline and the client's own limit are both 300 ms, the probe's taken first, as in production.
 */
class RecoveryHealthTest {

    private static final Duration LIMIT = Duration.ofMillis(300);
    private static final LinkClocks REAL_TIME = new LinkClocks(Clock.systemUTC(), Ticker.system());

    private LinkRig rig;
    private SpeakerClient client;
    private LinkedTransport transport;
    private ExecutorService pool;
    private Recovery recovery;

    @BeforeEach
    void start() {
        rig = new LinkRig(true, 1, 2);
        client = new SpeakerClient(Ticker.system(), LIMIT, LIMIT, 1_000_000);
        SonosCalls calls = new SonosCalls(client, rig.cache, new ZoneGroupStateParser(address -> true),
            new TransportStates());
        transport = new LinkedTransport(calls, rig.health, rig.cache, rig.hub, key -> { }, () -> { },
            Optional::empty,
            () -> new HouseholdStatus(Discovery.NONE, HouseholdChoice.NONE_FOUND, List.of(), null, 0, false, false),
            () -> new DeviceStatus(0, 0, 0, 0, false));
        pool = Executors.newVirtualThreadPerTaskExecutor();
        recovery = new Recovery(transport, rig.cache, rig.health, new Anchors(), rig.told, key -> { }, pool,
            new ManualScheduler(rig.clock), REAL_TIME, TestTimings.probing(LIMIT));
        rig.health.reachable(rig.player(1));
        rig.health.reachable(rig.player(2));
    }

    @AfterEach
    void stop() {
        rig.close();
        pool.close();
        client.close();
    }

    private void goSilent() {
        for (String action : new String[] {"GetTransportInfo", "GetVolume", "GetMute"}) {
            rig.speaker(1).always(action, new Held(rig.speaker(1).gate(), new FakeSpeaker.Answer(200, "")));
        }
    }

    @Test
    void probesThatGetNoAnswerMarkAnOnlinePlayerOfflineOnTheSecondInARowAndNotTheFirst() {
        goSilent();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isFalse();
        assertThat(rig.health.status(rig.player(2)).online()).isTrue();
    }

    @Test
    void aProbeThatIsAnsweredInBetweenStartsTheCountAgain() {
        goSilent();
        recovery.probe();
        LinkRig.answerEverything(rig.speaker(1));
        recovery.probe();
        goSilent();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aCommandWhoseShortenedDeadlineExpiresStillDoesNotCountAgainstHealth() {
        goSilent();
        for (int i = 0; i < 3; i++) {
            CallResult<?> result = transport.transportInfo(rig.player(1),
                Deadline.after(Ticker.system(), Duration.ofMillis(100)));
            assertThat(result).isInstanceOf(CallResult.TimedOut.class);
        }
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    private void silent(String action) {
        rig.speaker(1).always(action, new Held(rig.speaker(1).gate(), new FakeSpeaker.Answer(200, "")));
    }

    @Test
    void aProbeWhoseTransportCallIsAnsweredButWhoseVolumeCallIsNotDoesNotCountATimeout() {
        silent("GetVolume");
        recovery.probe();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeWhoseVolumeCallIsAnsweredButWhoseTransportCallIsNotDoesNotCountATimeout() {
        silent("GetTransportInfo");
        recovery.probe();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeWhoseTransportAndVolumeCallsAreSilentButWhoseMuteCallIsAnsweredDoesNotCountATimeout() {
        silent("GetTransportInfo");
        silent("GetVolume");
        recovery.probe();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeWhoseOnlySilentCallIsTheMuteDoesNotCountATimeout() {
        silent("GetMute");
        recovery.probe();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeWhoseOnlyAnsweredCallIsTheTransportCallDoesNotCountATimeout() {
        silent("GetVolume");
        silent("GetMute");
        recovery.probe();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeWhoseOnlyAnsweredCallIsTheVolumeCallDoesNotCountATimeout() {
        silent("GetTransportInfo");
        silent("GetMute");
        recovery.probe();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeThatEveryCallFailedAtOnceIsNotATimeoutSoOneSilentProbeAfterItLeavesThePlayerOnline() {
        for (String action : new String[] {"GetTransportInfo", "GetVolume", "GetMute"}) {
            rig.speaker(1).fail(action, 500, "");
        }
        recovery.probe();
        goSilent();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GetTransportInfo", "GetVolume", "GetMute"})
    void aProbeWhoseOnlyUnansweredCallIsOneKindCountsATimeoutWhenTheOtherCallsFailAtOnce(String silent) {
        for (String action : new String[] {"GetTransportInfo", "GetVolume", "GetMute"}) {
            if (action.equals(silent)) {
                silent(action);
            } else {
                rig.speaker(1).fail(action, 500, "");
            }
        }
        recovery.probe();
        goSilent();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"GetTransportInfo", "GetVolume", "GetMute"})
    void aProbeAnsweredByOnlyOneKindOfCallIsNotCountedSoOneSilentProbeAfterItLeavesThePlayerOnline(String answered) {
        for (String action : new String[] {"GetTransportInfo", "GetVolume", "GetMute"}) {
            if (!action.equals(answered)) {
                silent(action);
            }
        }
        recovery.probe();
        goSilent();
        recovery.probe();
        assertThat(rig.health.status(rig.player(1)).online()).isTrue();
    }

    @Test
    void aProbeWithTimeToSpareLetsTheClientsOwnDeadlineCountAndIsNotCountedAgain() {
        Recovery patient = new Recovery(transport, rig.cache, rig.health, new Anchors(), rig.told, key -> { }, pool,
            new ManualScheduler(rig.clock), REAL_TIME, TestTimings.probing(Duration.ofSeconds(5)));
        goSilent();
        patient.probe();
        // Every call ran the client's own deadline, and each was counted by health on its own: two in a row.
        assertThat(rig.health.status(rig.player(1)).online()).isFalse();
    }
}
