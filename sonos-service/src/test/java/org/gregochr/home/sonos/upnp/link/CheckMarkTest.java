package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceStatus;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerClient;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.gregochr.home.sonos.upnp.ZoneGroupStateParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A real command and a real check are marked when they start: an answer that arrives while their calls are held
 * outdates the failure those calls then end in. Both clients are in no hurry, so a held call ends only when let go.
 */
class CheckMarkTest {

    private static final List<String> CHECK = List.of("GetTransportInfo", "GetVolume", "GetMute");

    private final LinkRig rig = new LinkRig(true, 1);
    private final ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        rig.close();
        pool.close();
    }

    @BeforeEach
    void startOnline() {
        rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
    }

    /** The speaker holds these calls, then drops their connections, so they cannot connect. */
    private CountDownLatch dropsWhenOpened(String... actions) {
        FakeSpeaker speaker = rig.speaker(1);
        CountDownLatch gate = speaker.gate();
        for (String action : actions) {
            speaker.always(action, new Held(gate, new Reset()));
        }
        return gate;
    }

    /** A transport and a recovery that are in no hurry, so that a held call ends only when it is let go. */
    private <T> CompletableFuture<T> whileAnswering(CountDownLatch gate, String action,
                                                    Function<LinkedTransport, T> call)
            throws Exception {
        try (SpeakerClient patient = new SpeakerClient(rig.ticker, TestPatience.NETWORK, TestPatience.NETWORK,
                1_000_000)) {
            LinkedTransport slow = transport(patient);
            CompletableFuture<T> done = CompletableFuture.supplyAsync(() -> call.apply(slow), pool);
            Eventually.await("the call to arrive", () -> seen(action) == 1);
            rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
            gate.countDown();
            done.get(TestPatience.SECONDS, TimeUnit.SECONDS);
            return done;
        }
    }

    @Test
    void aCommandIsMarkedWhenItStartsSoAnAnswerDuringItOutdatesItsFailure() throws Exception {
        CountDownLatch gate = dropsWhenOpened("Pause");
        CompletableFuture<CallResult<Void>> pause = whileAnswering(gate, "Pause",
            slow -> slow.pause(rig.player(1), Deadline.after(rig.ticker, TestPatience.NETWORK)));
        assertThat(pause.join()).isInstanceOf(CallResult.Unreachable.class);
        assertThat(online()).isTrue();
    }

    @Test
    void aCheckIsMarkedWhenItStartsSoAnAnswerDuringItOutdatesItsFailures() throws Exception {
        CountDownLatch gate = dropsWhenOpened(CHECK.toArray(String[]::new));
        whileAnswering(gate, "GetMute", slow -> {
            Recovery patient = new Recovery(slow, rig.cache, rig.health, new Anchors(), rig.told, key -> { },
                pool, new ManualScheduler(rig.clock), rig.clocks, TestTimings.probing(TestPatience.NETWORK));
            patient.probe();
            return true;
        });
        assertThat(online()).isTrue();
    }

    private LinkedTransport transport(SpeakerClient speakers) {
        SonosCalls calls = new SonosCalls(speakers, rig.cache, new ZoneGroupStateParser(address -> true),
            new TransportStates());
        return new LinkedTransport(calls, rig.health, rig.cache, rig.hub, key -> { }, () -> { }, Optional::empty,
            () -> new HouseholdStatus(Discovery.NONE, HouseholdChoice.NONE_FOUND, List.of(), null, 0, false, false),
            () -> new DeviceStatus(0, 0, 0, 0, false));
    }

    private boolean online() {
        return rig.health.status(rig.player(1)).online();
    }

    private long seen(String action) {
        return rig.speaker(1).requests().stream().filter(request -> request.soapAction().contains("#" + action + "\""))
            .count();
    }
}
