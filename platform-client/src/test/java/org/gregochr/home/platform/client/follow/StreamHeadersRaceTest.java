package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.client.testing.ClaimingClient;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * The claim decides whether the open worked, not the headers clock: a stub client hands the headers to the body
 * handler (which claims the session) and never completes the response, so the wait can only time out after the claim.
 */
class StreamHeadersRaceTest {

    private final AtomicInteger open = new AtomicInteger();
    private final AtomicReference<StreamSession.Result> result = new AtomicReference<>();
    private Freshness freshness;
    private FollowerRig rig;
    private StreamSession session;

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private void newSession(HttpClient http) throws Exception {
        rig = FollowerRig.hue();
        freshness = new Freshness(Duration.ofSeconds(30), rig.clock.ticker());
        StreamOrder order = new StreamOrder(event -> StreamHandler.NOTHING, null);
        StreamSession.Parts parts = new StreamSession.Parts(http, rig.server.eventsUri(),
            FollowerRig.shortTimeouts(Duration.ofMillis(1), 1_048_576L), rig.environment(), order,
            new EventReader("hue"), freshness, () -> { }, open, FollowerRig.stream("hue", rig.server.eventsUri()),
            () -> { }, () -> { },
            tick -> { });
        session = new StreamSession(parts, order.begin().generation(), null);
    }

    private Thread running() {
        Thread runner = new Thread(() -> {
            try {
                result.set(session.run());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "session-runner");
        runner.start();
        return runner;
    }

    @Test
    void headersThatClaimedTheSessionJustAsTheWaitRanOutLeaveTheConnectionOpen() throws Exception {
        newSession(ClaimingClient.eventStream());
        Thread runner = running();

        FollowerRig.until("the session to carry on into the stream", () -> rig.scheduler.pendingTasks() > 0);

        assertThat(open).as("the claimed connection is still counted").hasValue(1);
        assertThat(freshness.connected()).isTrue();
        assertThat(result.get()).as("it has not ended").isNull();
        session.finish(StreamSession.End.STOPPED, "stopped");
        runner.join(TestPatience.NETWORK.toMillis());
        assertThat(runner.isAlive()).as("the session returned").isFalse();
        assertThat(result.get().end()).isEqualTo(StreamSession.End.STOPPED);
        assertThat(open).hasValue(0);
    }

    @Test
    void headersThatNeverClaimedTheSessionFailTheOpenOnTheTimeout() throws Exception {
        newSession(new ClaimingClient(500, "text/plain"));

        StreamSession.Result outcome = session.run();

        assertThat(outcome.end()).isEqualTo(StreamSession.End.OPEN_FAILED);
        assertThat(outcome.reason()).isEqualTo("timeout");
        assertThat(open).hasValue(0);
    }
}
