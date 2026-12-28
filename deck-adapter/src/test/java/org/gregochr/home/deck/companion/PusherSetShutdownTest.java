package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.deck.testing.FakeCompanion.Gate;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A stop in the middle of an ordered set: the set that has begun is finished, in its half of the shutdown budget,
 * before the given values; no other set is begun. {@code a} and {@code b} are the parts, {@code c} the guard.
 */
class PusherSetShutdownTest {

    private static final List<String> SET_REQUESTS = List.of("c=", "a=1", "b=1", "c=go");

    private final PusherRig rig = new PusherRig(List.of(PusherRig.SET),
        PusherSettings.defaults(Duration.ofSeconds(60)), null).started();
    private final Instant start = rig.clock.instant();

    @AfterEach
    void stopTheWorker() {
        rig.close();
    }

    private static Map<String, String> links() {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("hue_link", "offline");
        values.put("sonos_link", "offline");
        return values;
    }

    private void offerSet() {
        rig.pusher.offer(Map.of("a", "1", "b", "1", "c", "go"));
    }

    private CompletableFuture<Void> stop() {
        return PusherRig.async(() -> rig.pusher.shutdown(links()));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void aStopDuringAnyRequestOfASetFinishesItAndThenSendsTheLinks(int held) throws Exception {
        Gate gate = rig.companion.hold(held);
        offerSet();
        for (int call = 1; call < held; call++) {
            rig.companion.awaitCalls(call);
            rig.advanceToNextCall();
        }
        gate.awaitArrived();

        Instant stopAt = rig.clock.instant();
        CompletableFuture<Void> stopping = stop();
        rig.waiter.awaitUntilRecorded(stopAt.plus(Duration.ofSeconds(4)));
        gate.release();
        for (int call = held + 1; call <= SET_REQUESTS.size() + 2; call++) {
            rig.advanceToNextCall();
            rig.companion.awaitCalls(call);
        }
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        List<String> expected = new ArrayList<>(SET_REQUESTS);
        expected.add("hue_link=offline");
        expected.add("sonos_link=offline");
        assertThat(rig.companion.pushed()).containsExactlyElementsOf(expected);
    }

    @Test
    void aSetThatOutlivesItsHalfOfTheBudgetGivesWayToTheLinks() throws Exception {
        Gate gate = rig.companion.hold(1);
        offerSet();
        gate.awaitArrived();
        CompletableFuture<Void> stopping = stop();
        rig.waiter.awaitUntilRecorded(start.plus(Duration.ofSeconds(4)));

        rig.scheduler.advance(Duration.ofSeconds(1));
        gate.release();
        rig.companion.awaitCalls(2);
        rig.advanceToNextCall();
        rig.companion.awaitCalls(3);
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.companion.pushed()).containsExactly("c=", "hue_link=offline", "sonos_link=offline");
    }

    @Test
    void aStopBeginsNoSetThatHasNotBegun() throws Exception {
        Gate gate = rig.companion.hold(1);
        rig.offer("d", "1");
        gate.awaitArrived();
        offerSet();
        CompletableFuture<Void> stopping = stop();
        rig.waiter.awaitUntilRecorded(start.plus(Duration.ofSeconds(4)));

        gate.release();
        rig.advanceToNextCall();
        rig.companion.awaitCalls(2);
        rig.advanceToNextCall();
        rig.companion.awaitCalls(3);
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);

        assertThat(rig.companion.pushed()).containsExactly("d=1", "hue_link=offline", "sonos_link=offline");
    }
}
