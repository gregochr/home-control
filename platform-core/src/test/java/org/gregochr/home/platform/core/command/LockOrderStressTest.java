package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/**
 * Concurrent enqueues, reports and settle timeouts on one resource, with a real worker. A lock-order mistake between
 * the queue lock and the state-store lock shows up as a deadlock, which the timeout turns into a failure. A ledger
 * of every accepted command proves that none is lost: each one ends with exactly one final outcome, and exactly the
 * commands that succeeded for real were executed, once.
 *
 * <p>The clock is stepped once per accepted command, so a command's settle timeout (30 steps) always passes within 30
 * newer acceptances however slowly the machine runs: a fixed number of steps could end early on a loaded machine and
 * leave commands unsettled while the store, which keeps the newest 1,000 outcomes, evicted them. The ledger also
 * reads each outcome before 400 newer ones are accepted and keeps what it read, and the stepped clock stays inside
 * the outcome store's TTL. An earlier version stepped the clock 3,000 s, past the TTL, so the last command's outcome
 * could expire before the assertion read it. The ledger's two readers (the producers each read on their own thread)
 * are serialized: a reader that was descheduled halfway through a snapshot could otherwise reach a command that the
 * other reader had read and the store had since evicted, and call it lost.
 */
class LockOrderStressTest {

    /** The length of a stress run, not patience: 3000 rounds need real time whatever PIT's patience is. */
    private static final Duration LIMIT = Duration.ofSeconds(60);
    private static final int ROUNDS = 3000;
    private static final Duration STEP = Duration.ofMillis(100);
    private static final int IN_FLIGHT = 400;
    private static final Duration STALL = Duration.ofMillis(100);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen", "home");
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Ledger ledger = new Ledger(h);
    private final Instant origin = h.clock.instant();
    private final AtomicInteger sweeps = new AtomicInteger();

    /** The all-off stand-in: it says when it is running, then stays running until the test releases it. */
    private record AllOff(CountDownLatch started, CountDownLatch release) {
    }

    /** Every accepted command, how often it was executed, and the first final outcome seen for it. */
    private static final class Ledger {
        private final QueueHarness harness;
        private final Set<CommandId> pending = ConcurrentHashMap.newKeySet();
        private final Map<CommandId, Outcome> finals = new ConcurrentHashMap<>();
        private final Set<CommandId> lost = ConcurrentHashMap.newKeySet();
        private final Map<CommandId, AtomicInteger> executions = new ConcurrentHashMap<>();
        private final AtomicInteger accepted = new AtomicInteger();
        private final AtomicInteger activity = new AtomicInteger();
        private int seenActivity = -1;
        private long seenAtNanos = System.nanoTime();

        Ledger(QueueHarness harness) {
            this.harness = harness;
        }

        CommandId track(CommandId id) {
            accepted.incrementAndGet();
            pending.add(id);
            return id;
        }

        void executed(CommandId id) {
            activity.incrementAndGet();
            executions.computeIfAbsent(id, key -> new AtomicInteger()).incrementAndGet();
        }

        /**
         * Reads the status of everything not yet seen final. An unknown command is lost. It is synchronized, as is
         * {@link #settled}: two readers each working through their own snapshot of {@code pending} would let the
         * slower one reach a command that the faster one had already read and the store had since evicted, and
         * report it lost when it was not. Under the monitor each snapshot is current and each command is read once.
         */
        synchronized void observe() {
            for (CommandId id : Set.copyOf(pending)) {
                read(id);
            }
        }

        /** Takes what the store says of one command on to the ledger. The caller holds the monitor. */
        private void read(CommandId id) {
            var status = harness.queues.status(id);
            if (status.isEmpty()) {
                lost.add(id);
                pending.remove(id);
            } else if (status.get().phase() == CommandStatus.Phase.FINAL) {
                finals.putIfAbsent(id, status.get().outcome());
                activity.incrementAndGet();
                pending.remove(id);
            }
        }

        /** Holds the caller back while too many accepted commands have not yet been read. */
        void throttle() {
            while (pending.size() > IN_FLIGHT) {
                observe();
                nudge();
                Thread.yield();
            }
        }

        /**
         * Steps the clock one {@code STEP} when nothing has run or finished for {@code STALL}. A command that has
         * run is only final once its settle timeout passes, and the timeouts thread may already be done, so
         * something has to keep time moving. The stall is real time, so a loaded machine that is merely slow does
         * not push the stepped clock towards the TTL.
         */
        synchronized void nudge() {
            long now = System.nanoTime();
            int current = activity.get();
            if (current != seenActivity) {
                seenActivity = current;
                seenAtNanos = now;
            } else if (now - seenAtNanos > STALL.toNanos()) {
                harness.scheduler.advance(STEP);
                seenAtNanos = now;
            }
        }

        /**
         * Whether a command has a final outcome on the ledger. The ledger keeps what it has read, so this holds
         * after the outcome store has aged the outcome out or evicted it, which a direct status read would not.
         */
        synchronized boolean settled(CommandId id) {
            if (!finals.containsKey(id) && !lost.contains(id)) {
                read(id);
            }
            return finals.containsKey(id) || lost.contains(id);
        }

        int executedCount(CommandId id) {
            AtomicInteger count = executions.get(id);
            return count == null ? 0 : count.get();
        }
    }

    private static FakeCommandSpec allOff(AllOff allOff) {
        return FakeCommandSpec.named("all-off").payload(allOff).build();
    }

    /**
     * The clock steps once per accepted command ({@code ROUNDS} from the enqueuer, {@code ROUNDS / 3} from the
     * sweeper) and once per {@code STALL} of no progress, at most {@code 2 * LIMIT / STALL} times across the run and
     * the final wait. If that can reach the outcome store's TTL, outcomes could expire before they are read, so a
     * change to any of the constants that breaks the budget fails here, at once, instead of flaking.
     */
    @Test
    void theSteppedClockCannotReachTheOutcomeTtl() {
        long accepted = ROUNDS + ROUNDS / 3;
        long nudges = 2 * LIMIT.toMillis() / STALL.toMillis();

        assertThat(STEP.multipliedBy(accepted + nudges)).isLessThan(OutcomeStore.TTL);
    }

    @Test
    void enqueueReportAndSettleTimeoutsTogetherNeitherDeadlockNorLoseCommands() {
        h.behaviour = (command, context) -> {
            ledger.executed(command.id());
            if (command.spec() instanceof FakeCommandSpec spec && spec.payload() instanceof AllOff allOff) {
                allOff.started().countDown();
                allOff.release().await();
            }
            return new Outcome.Succeeded(false, null);
        };
        Instant start = h.clock.instant();
        h.queues.start();

        CompletableFuture<Void> enqueuer = CompletableFuture.runAsync(this::enqueueRounds, threads);
        CompletableFuture<Void> reporter = CompletableFuture.runAsync(this::reportRounds, threads);
        CompletableFuture<Void> sweeper = CompletableFuture.runAsync(this::sweepAcrossQueues, threads);
        CompletableFuture<Void> timeouts = CompletableFuture.runAsync(() -> stepTheClock(enqueuer, sweeper), threads);

        CompletableFuture.allOf(enqueuer, reporter, timeouts, sweeper).orTimeout(LIMIT.toSeconds(),
            TimeUnit.SECONDS).join();

        await().atMost(LIMIT).pollInterval(Duration.ofMillis(1)).until(() -> {
            ledger.observe();
            ledger.nudge();
            return ledger.pending.isEmpty();
        });
        assertQuiet(start);
        threads.shutdown();
        h.queues.shutdown(Duration.ofSeconds(2));
    }

    private void enqueueRounds() {
        for (int i = 0; i < ROUNDS; i++) {
            ledger.throttle();
            try {
                ledger.track(h.enqueue("lounge", i % 3 == 0 ? TestSpecs.off() : i % 3 == 1 ? TestSpecs.on()
                    : TestSpecs.toggle()));
            } catch (CommandRejectedException full) {
                assertThat(full.problem().status()).isEqualTo(429);
            }
        }
    }

    private void reportRounds() {
        for (int i = 0; i < ROUNDS; i++) {
            h.report("lounge", Map.of("lighting", i % 2 == 0 ? "on" : "off"));
        }
    }

    /** Steps the clock once per newly accepted command until both producers are done. */
    private void stepTheClock(CompletableFuture<Void> enqueuer, CompletableFuture<Void> sweeper) {
        int stepped = 0;
        while (!(enqueuer.isDone() && sweeper.isDone())) {
            int accepted = ledger.accepted.get();
            if (accepted == stepped) {
                Thread.yield();
            } else {
                stepped = accepted;
                h.scheduler.advance(STEP);
                h.queues.clearSettling(QueueHarness.room("lounge"));
            }
        }
    }

    private void assertQuiet(Instant start) {
        assertThat(h.state("lounge").pendingCommandId()).isNull();
        assertThat(h.state("kitchen").pendingCommandId()).isNull();
        assertThat(h.state("home").pendingCommandId()).isNull();
        assertThat(Duration.between(start, h.clock.instant())).as("the clock stayed inside the TTL")
            .isLessThan(OutcomeStore.TTL);
        assertThat(sweeps.get()).isEqualTo(ROUNDS / 3);
        assertEveryCommandHasOneFinalOutcome();
        assertThat(h.scheduler.failures()).isEmpty();
    }

    private void assertEveryCommandHasOneFinalOutcome() {
        assertThat(ledger.lost).as("commands that were accepted and then went unknown, clock +%s",
            Duration.between(origin, h.clock.instant())).isEmpty();
        assertThat(ledger.finals).as("one final outcome for each of the accepted commands")
            .hasSize(ledger.accepted.get());
        ledger.finals.forEach((id, outcome) -> {
            boolean ran = outcome instanceof Outcome.Succeeded succeeded && !succeeded.noop();
            assertThat(ledger.executedCount(id)).as("%s ended as %s", id, outcome).isEqualTo(ran ? 1 : 0);
            h.queues.status(id).ifPresent(now -> assertThat(now.outcome())
                .as("the outcome of %s did not change", id).isInstanceOf(outcome.getClass()));
        });
        assertThat(ledger.executions.keySet()).as("only accepted commands were executed")
            .isSubsetOf(ledger.finals.keySet());
    }

    /**
     * Sweeps two rooms on behalf of a command on a third queue, one round at a time: the stand-in is enqueued, the
     * sweeper waits until it is running (as the real all-off sweeps from inside its executor, so it is live), sweeps
     * both rooms, releases it and waits for it to finish. Every round also reads what the ledger has not yet read,
     * so that no outcome waits for 1,000 newer ones, which would evict it. At most one is in flight, so
     * {@code home}'s queue never fills and every round sweeps. The rooms are enqueued to, reported to and run
     * meanwhile: one queue lock at a time, so no lock order to get wrong.
     */
    private void sweepAcrossQueues() {
        CommandFamily lighting = CommandFamily.of(TestSpecs.LIGHTING);
        for (int i = 0; i < ROUNDS / 3; i++) {
            AllOff allOff = new AllOff(new CountDownLatch(1), new CountDownLatch(1));
            ledger.observe();
            ledger.throttle();
            CommandId into = ledger.track(h.enqueue("home", allOff(allOff)));
            try {
                assertThat(awaitStarted(allOff)).as("the stand-in started running").isTrue();
                h.queues.supersedeQueued(QueueHarness.room("lounge"), lighting, into);
                h.queues.supersedeQueued(QueueHarness.room("kitchen"), lighting, into);
                sweeps.incrementAndGet();
            } finally {
                allOff.release().countDown();
            }
            await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(1)).atMost(LIMIT)
                .until(() -> {
                    ledger.nudge();
                    return ledger.settled(into);
                });
        }
    }

    private static boolean awaitStarted(AllOff allOff) {
        try {
            return allOff.started().await(LIMIT.toSeconds(), TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the stand-in to start", e);
        }
    }
}
