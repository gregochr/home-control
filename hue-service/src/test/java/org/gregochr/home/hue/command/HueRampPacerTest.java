package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.gregochr.home.hue.bridge.BridgeLimiter;
import org.gregochr.home.hue.bridge.CallClass;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** The bridge-wide ramp budget: one call in flight, only while the limiter's line is empty, round-robin. */
class HueRampPacerTest {

    private static final long SECOND = Ticker.nanos(Duration.ofSeconds(1));
    private static final long START = RampViews.START_TICK;

    private final ManualClock clock = new ManualClock();
    private final ParkingWaiter waiter = new ParkingWaiter(clock);
    private final BridgeLimiter limiter = BridgeLimiter.standard(clock.ticker(), waiter);
    private final HueRampPacer pacer = new HueRampPacer(limiter);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    private static RampView ramp(long sequence) {
        return RampViews.linear().sequence(sequence).build();
    }

    @Test
    void aRampIsFirstDueAtItsStart() {
        assertThat(pacer.nextCall(ramp(1), START - 5 * SECOND)).hasValue(START);
    }

    @Test
    void anArmedRampIsDueWhenItsLastCallLands() {
        RampView ramp = RampViews.linear().armed(100, 110).landsAt(START + 4 * SECOND).build();

        assertThat(pacer.nextCall(ramp, START + SECOND)).hasValue(START + 4 * SECOND);
    }

    @Test
    void aRampKeepsASlotsSpacingAfterItsLastSentCall() {
        RampViews.Builder builder = RampViews.linear().armed(100, 110).landsAt(START + SECOND);
        RampView ramp = builder.build();
        pacer.sent(ramp.id(), START + 5 * SECOND);

        assertThat(pacer.nextCall(ramp, START + 5 * SECOND)).hasValue(START + 6 * SECOND);
    }

    @Test
    void aRampIsNeverDueAfterItsEnd() {
        RampView ramp = RampViews.linear().armed(100, 110).landsAt(START + 600 * SECOND).build();

        assertThat(pacer.nextCall(ramp, START)).hasValue(ramp.endTick());
    }

    @Test
    void oneRampIsChosenFromThoseDueAndTheRestWait() {
        assertThat(pacer.choose(List.of(ramp(1), ramp(2), ramp(3)), START)).hasSize(1);
    }

    @Test
    void nothingIsDueNothingIsChosen() {
        assertThat(pacer.choose(List.of(), START)).isEmpty();
    }

    @Test
    void ofTwoRampsTheOneThatHasWaitedLongestGoesFirstAndThenTheOther() {
        RampView first = ramp(1);
        RampView second = ramp(2);
        pacer.sent(first.id(), START + SECOND);

        assertThat(pacer.choose(List.of(first, second), START + 2 * SECOND)).containsExactly(second);
        pacer.sent(second.id(), START + 2 * SECOND);
        assertThat(pacer.choose(List.of(first, second), START + 3 * SECOND)).containsExactly(first);
    }

    @Test
    void rampsThatHaveNeverSentGoInTheOrderTheyWereAccepted() {
        RampView older = ramp(1);
        RampView newer = ramp(2);

        assertThat(pacer.choose(List.of(newer, older), START)).containsExactly(older);
    }

    @Test
    void aRampWhoseEndIsDueGoesBeforeOneThatHasWaitedLonger() {
        RampView ending = ramp(2);
        RampView waiting = new RampViews.Builder(RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 20, 80, null,
            null, 120_000)).sequence(1).build();
        pacer.sent(ending.id(), START + SECOND);

        assertThat(pacer.choose(List.of(waiting, ending), ending.endTick())).containsExactly(ending);
    }

    @Test
    void nothingIsChosenWhileAnotherRampsCallHoldsTheBudget() {
        RampView holder = ramp(1);
        assertThat(pacer.tryHold(holder.id())).isTrue();

        assertThat(pacer.choose(List.of(ramp(2)), START)).isEmpty();

        pacer.release(holder.id());
        assertThat(pacer.choose(List.of(ramp(2)), START)).hasSize(1);
    }

    @Test
    void nothingIsChosenWhileACallerWaitsAtTheLimiter() throws Exception {
        Deadline far = Deadline.after(clock.ticker(), Duration.ofDays(3000));
        assertThat(limiter.acquire(CallClass.GROUP, far)).isTrue();
        Future<Boolean> second = executor.submit(() -> limiter.acquire(CallClass.GROUP, far));
        waiter.awaitEntries(1);

        assertThat(pacer.choose(List.of(ramp(1)), START)).as("a user command is waiting").isEmpty();

        clock.advance(Duration.ofSeconds(1));
        assertThat(second.get()).isTrue();
        assertThat(pacer.choose(List.of(ramp(1)), START)).hasSize(1);
    }

    @Test
    void theBudgetBelongsToOneRampAtATimeAndARetryOfTheSameRampKeepsIt() {
        CommandId one = new CommandId(UUID.randomUUID());
        CommandId other = new CommandId(UUID.randomUUID());

        assertThat(pacer.tryHold(one)).isTrue();
        assertThat(pacer.tryHold(one)).as("the same ramp's retried call").isTrue();
        assertThat(pacer.tryHold(other)).isFalse();
    }

    @Test
    void aRampThatDoesNotHoldTheBudgetCannotReleaseIt() {
        CommandId one = new CommandId(UUID.randomUUID());
        CommandId other = new CommandId(UUID.randomUUID());
        pacer.tryHold(one);

        pacer.release(other);

        assertThat(pacer.tryHold(other)).isFalse();
        pacer.release(one);
        assertThat(pacer.tryHold(other)).isTrue();
    }

    @Test
    void lastSentIsRememberedPerRampAndForgetsTheOldestPastTheBound() {
        CommandId first = new CommandId(UUID.randomUUID());
        pacer.sent(first, START);
        assertThat(pacer.lastSent(first)).hasValue(START);
        assertThat(pacer.lastSent(new CommandId(UUID.randomUUID()))).isEmpty();

        for (int count = 0; count < 64; count++) {
            pacer.sent(new CommandId(UUID.randomUUID()), START + count);
        }

        assertThat(pacer.lastSent(first)).as("64 newer ramps pushed it out").isEmpty();
    }

    @Test
    void theRampChosenIsReservedSoASecondRampIsNotChosenBeforeItsPointTakesItsTurn() {
        RampView first = ramp(1);
        RampView second = ramp(2);
        assertThat(pacer.choose(List.of(first, second), START)).containsExactly(first);

        assertThat(pacer.choose(List.of(second), START + SECOND / 2)).as("the gap before tryHold").isEmpty();
        assertThat(pacer.choose(List.of(first, second), START + SECOND / 2)).as("the same ramp may be chosen again")
            .containsExactly(first);
    }

    @Test
    void theReservationExpiresAfterASlot() {
        RampView first = ramp(1);
        RampView second = ramp(2);
        pacer.choose(List.of(first), START);

        assertThat(pacer.choose(List.of(second), START + SECOND - 1)).isEmpty();
        assertThat(pacer.choose(List.of(second), START + SECOND)).containsExactly(second);
    }

    @Test
    void releasingTheRampClearsItsReservation() {
        RampView first = ramp(1);
        RampView second = ramp(2);
        pacer.choose(List.of(first), START);

        pacer.release(first.id());

        assertThat(pacer.choose(List.of(second), START)).containsExactly(second);
    }

    @Test
    void releasingAnotherRampLeavesTheReservationAlone() {
        RampView first = ramp(1);
        RampView second = ramp(2);
        pacer.choose(List.of(first), START);

        pacer.release(second.id());

        assertThat(pacer.choose(List.of(second), START)).isEmpty();
    }

    @Test
    void threeRampsAreServedOneAtATimeInTurnWhateverTheSlot() {
        RampView one = ramp(1);
        RampView two = ramp(2);
        RampView three = ramp(3);
        List<CommandId> order = new java.util.ArrayList<>();

        for (int second = 0; second < 6; second++) {
            long now = START + second * SECOND;
            List<RampView> chosen = pacer.choose(List.of(one, two, three), now);
            assertThat(chosen).as("one call a slot, at second %d", second).hasSize(1);
            CommandId id = chosen.get(0).id();
            assertThat(pacer.tryHold(id)).isTrue();
            pacer.sent(id, now);
            pacer.release(id);
            order.add(id);
        }

        assertThat(order).containsExactly(one.id(), two.id(), three.id(), one.id(), two.id(), three.id());
    }
}
