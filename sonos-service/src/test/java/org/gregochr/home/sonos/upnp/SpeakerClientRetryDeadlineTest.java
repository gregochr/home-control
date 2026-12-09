package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.gregochr.home.sonos.testing.FakeSpeaker.Stall;
import org.gregochr.home.sonos.testing.Fixtures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A call's retry on a stale connection reuses the call's deadline, so it gets only the time that is left of it, on the
 * monotonic ticker: neither a fresh budget, nor one that a step of the wall clock gave or took. The clock has a manual
 * ticker coupled to it ({@code advance} moves both, {@code jumpTo} only the wall clock) and the first attempt is held
 * on the fake speaker until the test has moved time, so the retry's budget is exact and nothing depends on a race.
 */
class SpeakerClientRetryDeadlineTest {

    private static final long BIG = 1_000_000;
    /** Three network patiences: a retry that is meant to be answered has at least one left, whatever the load. */
    private static final Duration OWN_LIMIT = TestPatience.NETWORK.multipliedBy(3);
    private static final List<SoapArg> INSTANCE = List.of(new SoapArg("InstanceID", "0"));

    private final ManualClock clock = new ManualClock();
    private final ManualTicker ticker = new ManualTicker();
    private FakeSpeaker speaker;
    private SpeakerClient client;

    @BeforeEach
    void start() {
        clock.coupleTicker(ticker);
        speaker = FakeSpeaker.start();
        client = new SpeakerClient(clock, clock.ticker(), TestPatience.NETWORK, OWN_LIMIT, BIG);
    }

    @AfterEach
    void stop() {
        client.close();
        speaker.close();
    }

    private Deadline commandDeadline(Duration length) {
        return Deadline.after(clock.ticker(), length);
    }

    private CompletableFuture<CallResult<Map<String, String>>> pause(Deadline deadline) {
        CompletableFuture<CallResult<Map<String, String>>> result = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                result.complete(client.soap(speaker.address(), Action.PAUSE, INSTANCE, deadline));
            } catch (RuntimeException | AssertionError e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }

    /**
     * Makes the first attempt reset after the test has let {@code elapsed} pass and stepped the wall clock; the retry
     * gets {@code retryReply}, or an answer when that is null.
     */
    private CallResult<Map<String, String>> resetAfter(Duration elapsed, Duration step, Deadline deadline,
                                                       FakeSpeaker.Reply retryReply) throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        speaker.once("Pause", new Held(gate, new Reset()));
        if (retryReply == null) {
            speaker.answer("Pause", Fixtures.text("soap/pause-response.xml"));
        } else {
            speaker.once("Pause", retryReply);
        }
        CompletableFuture<CallResult<Map<String, String>>> call = pause(deadline);
        speaker.awaitRequest();
        clock.advance(elapsed);
        clock.jumpTo(clock.instant().plus(step));
        gate.countDown();
        return call.get(TestPatience.NETWORK_SECONDS, TimeUnit.SECONDS);
    }

    /** As above, and the retry, if it is sent, is answered. */
    private CallResult<Map<String, String>> resetAfter(Duration elapsed, Duration step, Deadline deadline)
        throws Exception {
        return resetAfter(elapsed, step, deadline, null);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aRetryWhoseCallLimitIsUsedUpByTheFirstAttemptIsNotSentAndIsTheClientsOwnTimeout(long seconds)
        throws Exception {
        CallResult<Map<String, String>> result = resetAfter(OWN_LIMIT, Duration.ofSeconds(seconds),
            commandDeadline(OWN_LIMIT.plusSeconds(60)));

        assertThat(result).isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PAUSE, true));
        assertThat(speaker.requests()).as("only the first attempt was sent").hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aRetryWhoseCommandDeadlineIsUsedUpByTheFirstAttemptIsNotSentAndIsTheCommandsTimeout(long seconds)
        throws Exception {
        CallResult<Map<String, String>> result = resetAfter(TestPatience.NETWORK, Duration.ofSeconds(seconds),
            commandDeadline(TestPatience.NETWORK));

        assertThat(result).isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PAUSE, false));
        assertThat(speaker.requests()).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aRetryWithTimeLeftIsSentAndAnswered(long seconds) throws Exception {
        CallResult<Map<String, String>> result = resetAfter(TestPatience.NETWORK, Duration.ofSeconds(seconds),
            commandDeadline(OWN_LIMIT.plusSeconds(60)));

        assertThat(result).isEqualTo(new CallResult.Ok<>(Map.of()));
        assertThat(speaker.requests()).hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aRetryWhoseCommandHasLessLeftThanTheCallLimitButStillEnoughIsSentAndAnswered(long seconds)
        throws Exception {
        CallResult<Map<String, String>> result = resetAfter(TestPatience.NETWORK, Duration.ofSeconds(seconds),
            commandDeadline(TestPatience.NETWORK.multipliedBy(2)));

        assertThat(result).isEqualTo(new CallResult.Ok<>(Map.of()));
        assertThat(speaker.requests()).hasSize(2);
    }

    /**
     * The retry stalls. What is left of the command is one second, less than the call limit has left (two network
     * patiences), so the call must end after that second: a retry given a fresh budget, or the call's own, would still
     * be waiting when the test stops waiting for it.
     */
    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aRetryIsBoundedByWhatIsLeftOfTheCommandWhenThatIsLessThanTheCallLimit(long seconds) throws Exception {
        CallResult<Map<String, String>> result = resetAfter(TestPatience.NETWORK, Duration.ofSeconds(seconds),
            commandDeadline(TestPatience.NETWORK.plusSeconds(1)), new Stall());

        assertThat(result).isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PAUSE, false));
        assertThat(speaker.requests()).as("the retry was sent, and bounded").hasSize(2);
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aCommandDeadlineExactlyAsFarAsTheCallLimitIsTheCallsOwnTimeout(long seconds) throws Exception {
        client.close();
        client = new SpeakerClient(clock, clock.ticker(), TestPatience.NETWORK, Duration.ofMillis(300), BIG);
        speaker.always("Play", new Stall());
        clock.jumpTo(clock.instant().plusSeconds(seconds));

        CallResult<Map<String, String>> result = client.soap(speaker.address(), Action.PLAY, INSTANCE,
            commandDeadline(Duration.ofMillis(300)));

        assertThat(result).isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PLAY, true));
    }

    @ParameterizedTest
    @ValueSource(longs = {3600, -3600})
    void aCommandDeadlineOneNanosecondInsideTheCallLimitIsTheCommandsTimeout(long seconds) throws Exception {
        client.close();
        client = new SpeakerClient(clock, clock.ticker(), TestPatience.NETWORK, Duration.ofMillis(300), BIG);
        speaker.always("Play", new Stall());
        clock.jumpTo(clock.instant().plusSeconds(seconds));

        CallResult<Map<String, String>> result = client.soap(speaker.address(), Action.PLAY, INSTANCE,
            commandDeadline(Duration.ofMillis(300).minusNanos(1)));

        assertThat(result).isEqualTo(new CallResult.TimedOut<Map<String, String>>(Step.PLAY, false));
    }

    @Test
    void aCommandDeadlineOnAnotherTickerIsRefusedAndNothingIsSent() {
        Deadline other = Deadline.after(new ManualTicker(), Duration.ofSeconds(5));

        assertThatIllegalArgumentException().isThrownBy(
            () -> client.soap(speaker.address(), Action.PAUSE, INSTANCE, other));
        assertThat(speaker.requests()).isEmpty();
    }
}
