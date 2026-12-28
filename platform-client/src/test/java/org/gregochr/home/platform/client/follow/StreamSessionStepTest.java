package org.gregochr.home.platform.client.follow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.client.testing.Envelopes;
import org.gregochr.home.platform.client.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * What a connection does while it is open is measured on the monotonic ticker: the idle timeout ends it after 45 s of
 * silence whatever the wall clock does, and the loop's wait for it to end is always one progress slice long.
 */
class StreamSessionStepTest {

    private static final String RUN = "run1";
    private static final String SNAPSHOT = Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1,
        Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));
    private static final Duration NANO = Duration.ofNanos(1);
    private static final int LAPS = 20;

    private final StreamSettings settings = FollowerRig.settings(Duration.ofMillis(300), 1_048_576L);
    private FollowerRig rig;

    /** Opens a connection that is caught up and heard from now, with its idle watch scheduled. */
    private Connection online() throws Exception {
        rig = FollowerRig.of(settings);
        rig.clock.coupleTicker(new ManualTicker());
        rig.loop.start();
        Connection connection = rig.server.awaitConnection(1);
        connection.send(SNAPSHOT);
        rig.awaitAnnouncements(1);
        FollowerRig.until("the connection to be caught up", () -> rig.link() == LinkState.OK);
        FollowerRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);
        return connection;
    }

    @AfterEach
    void stop() throws Exception {
        if (rig != null) {
            rig.close();
        }
    }

    private void step(long seconds) {
        rig.clock.jumpTo(rig.clock.instant().plusSeconds(seconds));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aSilentConnectionIsIdleAfterFortyFiveSecondsOnTheTickerWhateverTheWallClockDoes(long stepSeconds)
            throws Exception {
        online();
        step(stepSeconds);

        rig.scheduler.advance(settings.idleTimeout().minus(NANO));
        assertThat(rig.freshness.connected()).as("1 ns before the idle timeout").isTrue();

        rig.scheduler.advance(NANO);
        assertThat(rig.freshness.connected()).as("exactly at the idle timeout").isFalse();
        assertThat(rig.link()).isEqualTo(LinkState.OFFLINE);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aStepAfterTheLastHeartbeatDoesNotMoveTheEndOfTheSilence(long stepSeconds) throws Exception {
        Connection connection = online();
        rig.scheduler.advance(Duration.ofSeconds(20));
        connection.send(": heartbeat\n\n");
        FollowerRig.until("the heartbeat to count", () -> rig.freshness.activityAge().isZero());
        step(stepSeconds);

        rig.scheduler.advance(settings.idleTimeout().minus(NANO));
        assertThat(rig.freshness.connected()).as("1 ns before 45 s of silence since the heartbeat").isTrue();
        rig.scheduler.advance(NANO);
        assertThat(rig.freshness.connected()).as("exactly 45 s since it").isFalse();
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void theWaitForAnOpenConnectionIsOneSliceOnTheTickerWhateverTheWallClockDoes(long stepSeconds) throws Exception {
        online();
        FollowerRig.until("the loop to wait for the connection", () -> rig.waiter.deadlines().size() == 1);
        step(stepSeconds);

        rig.awaitWaits(LAPS);

        assertThat(rig.waiter.deadlines()).as("the stepped wall clock made no new wait").hasSize(1);
        assertThat(rig.waiter.deadlines().get(0).remaining()).isEqualTo(settings.progressSlice());
    }
}
