package org.gregochr.home.deck.companion;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.deck.testing.FakeCompanion.Gate;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A stop with two emptied sets: both are filled, the nearer one first, and one that cannot be holds up neither. */
class PusherTwoSetsShutdownTest {

    private static final PushResult OK = new PushResult.Ok(200);
    private static final PushResult DOWN = new PushResult.Down("timeout");

    private final PusherRig rig = new PusherRig(Set.of("a", "b", "b2", "c", "d", "e", "hue_link"),
        List.of(new OrderedSet(List.of("a", "b", "b2"), "c"), new OrderedSet(List.of("d"), "e")),
        PusherSettings.defaults(Duration.ofSeconds(60)), null).started();

    @AfterEach
    void stopTheWorker() {
        rig.close();
    }

    /**
     * Fails each set's first part, so both guards are empty when this returns: the two-part set's first, then the
     * four-part set's, whose guard is the request that finds Companion answering again.
     */
    private void interruptBoth() throws Exception {
        rig.companion.answerNext(OK, DOWN, OK, DOWN);
        Gate first = rig.companion.hold(1);
        rig.pusher.offer(Map.of("d", "1", "e", "go"));
        first.awaitArrived();
        // Waiting before the first set fails, so that it is next when the failed one gives way.
        rig.pusher.offer(Map.of("a", "1", "b", "1", "b2", "1", "c", "go"));
        first.release();
        rig.advanceToNextCall();
        rig.companion.awaitCalls(2);
        Instant failed = rig.clock.instant();
        rig.advanceToNextCall();
        rig.advanceTo(failed.plus(Duration.ofSeconds(1)));
        rig.companion.awaitCalls(3);
        rig.advanceToNextCall();
        rig.companion.awaitCalls(4);
        Eventually.await("the second failure to be recorded",
            () -> "no".equals(rig.pusher.report().get("reachable")));
    }

    private void stopAndSend(int total) throws Exception {
        Instant stopAt = rig.clock.instant();
        CompletableFuture<Void> stopping = PusherRig.async(() -> rig.pusher.shutdown(Map.of("hue_link", "offline")));
        rig.waiter.awaitUntilRecorded(stopAt.plus(Duration.ofSeconds(4)));
        int made = rig.companion.calls().size();
        while (made < total) {
            rig.advanceToNextCall();
            rig.companion.awaitCalls(++made);
        }
        stopping.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
    }

    private List<String> afterTheFailures() {
        return rig.companion.pushed().stream().skip(4).toList();
    }

    @Test
    void bothAreFilledTheNearerOneFirst() throws Exception {
        interruptBoth();

        stopAndSend(13);

        // The set of d and e has less to do, so it is filled first, although the other's names sort before it.
        assertThat(afterTheFailures()).containsExactly("e=", "d=1", "e=go", "c=", "a=1", "b=1", "b2=1", "c=go",
            "hue_link=offline");
    }

    @Test
    void oneWithAMissingVariableDoesNotHoldUpTheOther() throws Exception {
        interruptBoth();
        rig.companion.answerFor("d", new PushResult.Missing());

        stopAndSend(12);

        assertThat(afterTheFailures()).containsExactly("e=", "d=1", "c=", "a=1", "b=1", "b2=1", "c=go",
            "hue_link=offline");
    }
}
