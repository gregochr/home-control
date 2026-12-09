package org.gregochr.home.deck.events;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.deck.testing.Envelopes;
import org.gregochr.home.deck.testing.FakeEventServer;
import org.gregochr.home.deck.testing.FakeEventServer.Connection;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The backoff pause and the reset of the backoff are measured on the monotonic ticker: a wall-clock step of an hour
 * either way neither ends a pause early nor stretches it, and neither makes a connection count as healthy for 60 s
 * when it was not, nor the other way round. The wall clock is stepped with {@code jumpTo}; only
 * {@code scheduler.advance} moves the ticker.
 */
class StreamLoopBackoffStepTest {

    private static final String RUN = "run1";
    private static final String SNAPSHOT = Envelopes.frame(RUN, 1, Envelopes.snapshot("hue", RUN, 1,
        Envelopes.resource("rooms/lounge", Envelopes.HUE_LIT, "null")));
    private static final Duration NANO = Duration.ofNanos(1);
    /** How many more trips round its wait the loop makes before a test says it has not reconnected. */
    private static final int LAPS = 20;

    private StreamRig rig;
    private ManualTicker ticker;

    private void start(FakeEventServer.Reply... script) throws Exception {
        rig = StreamRig.hue();
        ticker = new ManualTicker();
        rig.clock.coupleTicker(ticker);
        rig.server.script(script);
        rig.loop.start();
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

    /** Waits until the loop is parked on a backoff that ends {@code delay} from now on the ticker. */
    private void awaitParkedFor(Duration delay) {
        long end = ticker.getAsLong() + delay.toNanos();
        StreamRig.until("a wait that ends " + delay + " from now", () -> rig.waiter.deadlines().stream()
            .anyMatch(deadline -> deadline.tick() == end));
    }

    /** Moves the ticker and the wall clock on, and waits until the loop has gone round its wait again. */
    private void advanceAndWatch(Duration amount) throws InterruptedException {
        rig.scheduler.advance(amount);
        rig.awaitWaits(LAPS);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aPauseLastsItsLengthOnTheTickerWhateverTheWallClockDoes(long stepSeconds) throws Exception {
        start(FakeEventServer.status(500, null));
        awaitParkedFor(Duration.ofSeconds(1));

        step(stepSeconds);
        rig.awaitWaits(LAPS);
        assertThat(rig.server.requests()).as("the step did not end the pause").hasSize(1);

        advanceAndWatch(Duration.ofSeconds(1).minus(NANO));
        assertThat(rig.server.requests()).as("1 ns before the pause ends").hasSize(1);

        rig.scheduler.advance(NANO);
        assertThat(rig.server.awaitRequest(2)).as("exactly at the end of the pause").isNotNull();
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aLongerPauseIsMeasuredTheSameWayAfterAStep(long stepSeconds) throws Exception {
        start(FakeEventServer.status(500, null), FakeEventServer.status(500, null));
        awaitParkedFor(Duration.ofSeconds(1));
        step(stepSeconds);
        rig.scheduler.advance(Duration.ofSeconds(1));
        rig.server.awaitRequest(2);

        awaitParkedFor(Duration.ofSeconds(2));
        advanceAndWatch(Duration.ofSeconds(2).minus(NANO));
        assertThat(rig.server.requests()).as("1 ns before the second pause ends").hasSize(2);

        rig.scheduler.advance(NANO);
        assertThat(rig.server.awaitRequest(3)).isNotNull();
    }

    @ParameterizedTest
    @CsvSource({"3600, 0, 1", "-3600, 0, 1", "3600, 1, 4", "-3600, 1, 4"})
    void theConnectionMustHaveBeenCaughtUpSixtySecondsOnTheTickerToResetTheBackoff(long stepSeconds,
            long shortfallNanos, long expectedWaitSeconds) throws Exception {
        start(FakeEventServer.status(500, null), FakeEventServer.status(500, null));
        awaitParkedFor(Duration.ofSeconds(1));
        rig.scheduler.advance(Duration.ofSeconds(1));
        awaitParkedFor(Duration.ofSeconds(2));
        rig.scheduler.advance(Duration.ofSeconds(2));
        Connection connection = rig.server.awaitConnection(1);
        connection.send(SNAPSHOT);
        rig.awaitAnnouncements(1);
        StreamRig.until("the connection to be caught up", () -> rig.link() == LinkState.OK);
        StreamRig.until("the idle watch to be scheduled", () -> rig.scheduler.pendingTasks() > 0);

        rig.scheduler.advance(Duration.ofSeconds(30));
        connection.send(": heartbeat\n\n");
        StreamRig.until("the heartbeat to count", () -> rig.freshness.activityAge().isZero());
        step(stepSeconds);
        rig.scheduler.advance(Duration.ofSeconds(30).minusNanos(shortfallNanos));
        connection.end();

        awaitParkedFor(Duration.ofSeconds(expectedWaitSeconds));
        rig.scheduler.advance(Duration.ofSeconds(expectedWaitSeconds));
        assertThat(rig.server.awaitRequest(4)).as("the next connection follows that pause").isNotNull();
    }
}
