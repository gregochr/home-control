package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.junit.jupiter.api.Test;

/**
 * What one check tells health. Everything is ordered by events: the speaker drops a call only when the test opens its
 * gate, and no limit handed to the code decides anything.
 */
class SpeakerCheckTest {

    private static final List<String> CHECK = List.of("GetTransportInfo", "GetVolume", "GetMute");

    /** The sign voids all three failures to connect, and no call timed out: there is no silence to report. */
    @Test
    void aCheckThatOnlyFailsToConnectAfterASignOfLifeAsksOnceForEachFailureAndReportsNoSilence() throws Exception {
        try (LinkRig rig = new LinkRig(1);
             ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            FakeSpeaker speaker = rig.speaker(1);
            CountDownLatch gate = speaker.gate();
            CHECK.forEach(action -> speaker.always(action, new Held(gate, new Reset())));
            rig.health.reachable(rig.player(1), rig.health.mark(rig.player(1)));
            RecordedAsks asked = new RecordedAsks();
            rig.health.watch(asked);
            SpeakerCheck check = new SpeakerCheck(rig.transport, rig.cache, rig.health, rig.told, key -> { }, pool,
                () -> Deadline.after(rig.ticker, TestPatience.SOCKET));
            CompletableFuture<SpeakerCheck.Found> done = CompletableFuture.supplyAsync(
                () -> check.apply(rig.player(1), rig.health.mark(rig.player(1))), pool);
            Eventually.await("every call to arrive",
                () -> CHECK.stream().allMatch(action -> rig.count(action) == 1));

            rig.health.signOfLife(rig.player(1));
            gate.countDown();

            assertThat(done.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS).unreachable()).isTrue();
            assertThat(rig.health.status(rig.player(1)).online()).isTrue();
            assertThat(asked.calls).containsExactly("at once", "at once", "at once");
        }
    }
}
