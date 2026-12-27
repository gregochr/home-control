package org.gregochr.home.music.apple;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.BlockingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.junit.jupiter.api.Test;

class CallGateTest {

    private final ManualClock clock = new ManualClock();
    private final LongSupplier ticker = clock.ticker();
    private final CallGate gate = new CallGate(ticker, new AdvancingWaiter(clock));

    private boolean turn(CallGate on, CallGate.Use use) throws InterruptedException {
        return on.acquire(use, Deadline.after(ticker, AppleSearcher.TURN));
    }

    /** Takes a turn and gives it back, as a call that has finished does. */
    private boolean call(CallGate.Use use) throws InterruptedException {
        boolean given = turn(gate, use);
        if (given) {
            gate.release();
        }
        return given;
    }

    private int calls(CallGate.Use use, int attempts) throws InterruptedException {
        int given = 0;
        for (int attempt = 0; attempt < attempts; attempt++) {
            given += call(use) ? 1 : 0;
        }
        return given;
    }

    @Test
    void aMinuteHasTenSearchesAndFiveLookupsAndNeitherTakesTheOthers() throws Exception {
        Instant start = clock.instant();

        assertThat(calls(CallGate.Use.SEARCH, 20)).isEqualTo(10);
        assertThat(calls(CallGate.Use.LIST, 20)).isEqualTo(5);
        // Refused at once: the budget will not have room within the 2 s, so nobody is made to wait.
        assertThat(clock.instant()).isEqualTo(start);
    }

    @Test
    void theMinuteSlidesAndACallWaitsForRoomThatComesInTime() throws Exception {
        calls(CallGate.Use.SEARCH, 10);
        clock.advance(Duration.ofSeconds(57));
        assertThat(call(CallGate.Use.SEARCH)).isFalse();

        clock.advance(Duration.ofSeconds(2));
        Instant before = clock.instant();

        assertThat(call(CallGate.Use.SEARCH)).isTrue();
        assertThat(Duration.between(before, clock.instant())).isEqualTo(Duration.ofSeconds(1));
    }

    @Test
    void callsOlderThanAMinuteAreForgotten() throws Exception {
        calls(CallGate.Use.SEARCH, 10);
        clock.advance(CallGate.WINDOW.multipliedBy(2));

        assertThat(gate.freeIn(CallGate.Use.SEARCH)).isZero();
        assertThat(calls(CallGate.Use.SEARCH, 20)).isEqualTo(10);
    }

    @Test
    void roomThatComesExactlyAtTheEndOfTheTurnIsTaken() throws Exception {
        calls(CallGate.Use.SEARCH, 10);
        clock.advance(CallGate.WINDOW.minus(AppleSearcher.TURN));

        assertThat(call(CallGate.Use.SEARCH)).isTrue();
    }

    @Test
    void lookingAtTheGateLeavesItFreeForOtherThreads() throws Exception {
        assertThat(gate.freeIn(CallGate.Use.SEARCH)).isZero();
        assertThat(gate.closed()).isFalse();

        assertThat(waiting(gate).get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void oneCallAtATimeWhateverItIsFor() throws Exception {
        assertThat(turn(gate, CallGate.Use.LIST)).isTrue();
        Instant before = clock.instant();

        assertThat(turn(gate, CallGate.Use.SEARCH)).isFalse();

        assertThat(Duration.between(before, clock.instant())).isEqualTo(AppleSearcher.TURN);
        gate.release();
        assertThat(turn(gate, CallGate.Use.SEARCH)).isTrue();
    }

    @Test
    void aTurnGivenBackWakesTheNextWaiter() throws Exception {
        BlockingWaiter waiter = new BlockingWaiter();
        CallGate shared = new CallGate(ticker, waiter);
        assertThat(turn(shared, CallGate.Use.SEARCH)).isTrue();
        CompletableFuture<Boolean> second = waiting(shared);
        waiter.awaitWaits(1);

        shared.release();

        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void closingLetsAWaiterGoAndGivesNoMoreTurns() throws Exception {
        BlockingWaiter waiter = new BlockingWaiter();
        CallGate shared = new CallGate(ticker, waiter);
        turn(shared, CallGate.Use.SEARCH);
        CompletableFuture<Boolean> second = waiting(shared);
        waiter.awaitWaits(1);

        shared.close();

        assertThat(second.get(TestPatience.SECONDS, TimeUnit.SECONDS)).isFalse();
        assertThat(shared.closed()).isTrue();
        shared.release();
        assertThat(turn(shared, CallGate.Use.LIST)).isFalse();
    }

    private CompletableFuture<Boolean> waiting(CallGate shared) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        Thread.ofVirtual().start(() -> {
            try {
                result.complete(turn(shared, CallGate.Use.SEARCH));
            } catch (InterruptedException e) {
                result.completeExceptionally(e);
            }
        });
        return result;
    }
}
