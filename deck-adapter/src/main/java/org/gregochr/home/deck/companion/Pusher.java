package org.gregochr.home.deck.companion;

import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.time.Backoff;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns everything sent to Companion (STEP-5 5b, "The pusher"): one worker thread, {@code deck-companion}, sends one
 * request at a time, in the order the variables first became pending, at least {@code spacing} (50 ms) between the
 * starts of two requests, each with one overall deadline. What to send, and what each answer means, is decided by
 * {@link PushBook}; this class adds the thread, the waiting and the shutdown push.
 *
 * <p>{@link #offer} takes a short lock and signals the worker; it never waits for a request, so a stream's thread
 * can call it. A resync every {@code resyncPeriod} forgets what Companion holds, so every variable is sent again from
 * the latest offered values; Companion coming back after a failure does the same.
 *
 * <p><b>Time.</b> Every wait and deadline here is a {@link Deadline} on the monotonic ticker, and the waits go
 * through the {@link Waiter}, so a step of the wall clock changes none of it. The worker takes the lock only to
 * decide and to record, never while a request is on the wire.
 *
 * <p>Logs name variables, statuses and counts, never a value.
 */
public final class Pusher {

    private static final Logger LOG = LoggerFactory.getLogger(Pusher.class);
    private static final Duration IDLE_WAIT = Duration.ofHours(1);

    /**
     * What the pusher is given instead of reaching for the system.
     *
     * @param ticker the monotonic source every deadline is measured on
     * @param waiter the wait seam
     * @param random jitters the backoff
     * @param scheduler runs the resync
     * @param liveness the registry the worker's liveness check joins
     */
    public record Environment(LongSupplier ticker, Waiter waiter, RandomGenerator random, Scheduler scheduler,
            LivenessRegistry liveness) {
    }

    private final CompanionApi api;
    private final PusherSettings settings;
    private final Environment environment;
    private final Backoff backoff;
    private final PushBook book;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition wake = lock.newCondition();
    private final Condition done = lock.newCondition();
    private final AtomicLong rounds = new AtomicLong();
    private volatile Thread worker;
    private volatile boolean ended;
    private ScheduledHandle resyncTask;
    private volatile boolean stopRequested;
    private Map<String, String> finalPushes = Map.of();
    private Deadline finalBudget;
    private Deadline finalSetLimit;
    private Deadline nextStart;
    private Deadline retryAt;
    private int attempt;

    /**
     * Creates the pusher and registers its liveness check. It sends nothing until {@link #start()}.
     *
     * @param names every variable the pusher may be offered; nothing else is accepted
     * @param api how to set a variable
     * @param settings spacing, deadlines and backoff
     * @param environment the ticker, waiter, jitter source, scheduler and liveness registry
     */
    public Pusher(Set<String> names, CompanionApi api, PusherSettings settings, Environment environment) {
        this(names, List.of(), api, settings, environment);
    }

    /**
     * As the other, with variables that are sent only in their set's order.
     *
     * @param names every variable the pusher may be offered
     * @param ordered the sets among them; a set's variables are offered together, in one call
     * @param api how to set a variable
     * @param settings spacing, deadlines and backoff
     * @param environment the ticker, waiter, jitter source, scheduler and liveness registry
     */
    public Pusher(Set<String> names, List<OrderedSet> ordered, CompanionApi api, PusherSettings settings,
            Environment environment) {
        this.api = api;
        this.settings = settings;
        this.environment = environment;
        this.backoff = new Backoff(settings.backoffInitial(), settings.backoffMax(), environment.random());
        this.book = new PushBook(names, ordered);
        environment.liveness().register("deck-companion", this::liveness);
    }

    /**
     * Fails when the worker thread is gone though nobody asked it to stop (an {@link Error}, an unexpected exception
     * or a stray interrupt): nothing would reach Companion again.
     */
    private Liveness liveness() {
        if (ended && !stopRequested) {
            return Liveness.failing("the Companion push thread has died");
        }
        return Liveness.OK;
    }

    /** Starts the worker thread and the resync. */
    public void start() {
        lock.lock();
        try {
            if (worker != null) {
                throw new IllegalStateException("The Companion pusher was already started");
            }
            Thread thread = new Thread(this::run, "deck-companion");
            thread.setDaemon(true);
            worker = thread;
            resyncTask = environment.scheduler().scheduleAtFixedRate(this::resync, settings.resyncPeriod(),
                settings.resyncPeriod());
            thread.start();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Offers the latest value of some variables. A value Companion already holds, or is being sent, is not sent
     * again; a value that changes before it is sent replaces the earlier one. It never waits for a request.
     *
     * @param values the values by variable name
     * @throws IllegalArgumentException if a name is not a configured variable; nothing is taken then
     */
    public void offer(Map<String, String> values) {
        lock.lock();
        try {
            values.keySet().forEach(book::requireKnown);
            values.forEach(book::offer);
            wake.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /** Forgets what Companion holds and refused, so every variable is sent again from the latest values. */
    public void resync() {
        lock.lock();
        try {
            book.resync();
            wake.signalAll();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Reports where one variable's push stands.
     *
     * @param name a configured variable
     * @return its status
     * @throws IllegalArgumentException if the name is not a configured variable
     */
    public PushStatus status(String name) {
        lock.lock();
        try {
            return book.status(name);
        } finally {
            lock.unlock();
        }
    }

    /**
     * Every configured variable's push status, read under one lock so that no resync or answer can land halfway.
     *
     * @return the statuses by variable name
     */
    public Map<String, PushStatus> statuses() {
        lock.lock();
        try {
            return book.statuses();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Describes Companion for the informational health component: counts and one word only.
     *
     * @return {@code reachable} ({@code unknown} until Companion has answered or failed once, then {@code yes} or
     *     {@code no}), {@code pending}, {@code missing} and {@code parked}
     */
    public Map<String, Object> report() {
        lock.lock();
        try {
            Map<String, Object> report = new LinkedHashMap<>();
            report.put("reachable", book.reach().wire());
            report.put("pending", book.pendingCount());
            report.put("missing", book.missingCount());
            report.put("parked", book.parkedCount());
            return report;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Refills the guards of ordered sets that were emptied, pushes the given values ahead of anything pending, best
     * effort and within one budget, then stops the worker. The sets may use the first half of the budget, so that
     * the values always keep the other half; no other set is touched. A request
     * that is already in flight counts against the budget. If the worker has not finished within the
     * budget and the grace after it, it is interrupted and this returns. A second call does nothing. The request
     * already in flight when this is called keeps its own deadline (up to {@code pushDeadline}) and may use up the
     * budget, so the final values are best effort.
     *
     * @param last the variables and values to push, in order
     * @throws IllegalArgumentException if a name is not a configured variable; nothing is stopped then
     */
    public void shutdown(Map<String, String> last) {
        Thread thread;
        lock.lock();
        try {
            last.keySet().forEach(book::requireKnown);
            if (worker == null || stopRequested) {
                return;
            }
            thread = worker;
            finalPushes = new LinkedHashMap<>(last);
            finalBudget = Deadline.after(environment.ticker(), settings.shutdownBudget());
            finalSetLimit = Deadline.after(environment.ticker(), settings.shutdownBudget().dividedBy(2));
            stopRequested = true;
            resyncTask.cancel();
            wake.signalAll();
            awaitFinished(finalBudget.plusNanos(settings.shutdownGrace().toNanos()));
        } finally {
            lock.unlock();
        }
        if (!ended) {
            LOG.warn("The Companion push thread did not stop in time and is interrupted");
            thread.interrupt();
        }
    }

    /** Waits, with the lock held, until the worker has finished or the deadline passes. */
    private void awaitFinished(Deadline limit) {
        try {
            while (!ended && !limit.hasPassed()) {
                environment.waiter().awaitUntil(done, limit);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Whether the worker has started and its loop has not ended: a test seam. */
    boolean running() {
        return worker != null && !ended;
    }

    /** The worker thread, or null before {@link #start()}: a test seam. */
    Thread workerThread() {
        return worker;
    }

    /** How many times the worker has gone round its loop: a test seam to see that it has looked again. */
    long rounds() {
        return rounds.get();
    }

    /** What the worker does next: send this, or (when {@code push} is null) stop. */
    private record Step(PushBook.Push push, Deadline limit) {
        static final Step STOP = new Step(null, null);
    }

    /**
     * Runs the loop. The worker takes the lock only to decide what to do and to record what happened, never across
     * a request. However the loop ends (a requested stop, an {@link Error}, an unexpected exception, a stray
     * interrupt) it is marked ended and wakes a shutdown that waits for it. The liveness check fails for a worker
     * that has ended though nobody asked it to stop. Only the class name of a failure is logged.
     */
    private void run() {
        try {
            loop();
        } catch (InterruptedException e) {
            // Restoring the flag is required (Sonar S2142) but nothing can observe it: the thread ends in the
            // finally below, which takes an uninterruptible lock, and nothing reads the flag afterwards.
            Thread.currentThread().interrupt();
        } catch (RuntimeException | Error e) {
            LOG.error("The Companion push thread died of {}", e.getClass().getSimpleName());
            throw e;
        } finally {
            markEnded();
        }
    }

    private void markEnded() {
        lock.lock();
        try {
            ended = true;
            done.signalAll();
        } finally {
            lock.unlock();
        }
    }

    private void loop() throws InterruptedException {
        while (true) {
            Step step = nextStep();
            if (step == Step.STOP) {
                finishEmptiedSets();
                pushFinal();
                return;
            }
            PushResult result = call(step.push(), step.limit());
            lock.lock();
            try {
                book.record(step.push(), result);
                afterwards(result);
            } finally {
                lock.unlock();
            }
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
        }
    }

    /** Waits, with the lock, for a push whose turn has come, or for a stop. */
    private Step nextStep() throws InterruptedException {
        lock.lock();
        try {
            while (true) {
                rounds.incrementAndGet();
                if (stopRequested) {
                    return Step.STOP;
                }
                if (!gatesOpen()) {
                    continue;
                }
                Optional<PushBook.Push> next = book.next();
                if (next.isPresent()) {
                    nextStart = Deadline.after(environment.ticker(), settings.spacing());
                    return new Step(next.get(), Deadline.after(environment.ticker(), settings.pushDeadline()));
                }
                environment.waiter().awaitUntil(wake, Deadline.after(environment.ticker(), IDLE_WAIT));
            }
        } finally {
            lock.unlock();
        }
    }

    /** Waits for the spacing and the backoff; true when neither has anything left to wait for. */
    private boolean gatesOpen() throws InterruptedException {
        if (nextStart != null && !nextStart.hasPassed()) {
            environment.waiter().awaitUntil(wake, nextStart);
            return false;
        }
        if (retryAt != null && !retryAt.hasPassed()) {
            environment.waiter().awaitUntil(wake, retryAt);
            return false;
        }
        return true;
    }

    /**
     * The backoff after a failure, or its reset after an answer. A failed variable stays pending and is sent again
     * in round-robin order: at the end of the pending variables, after the others that are waiting.
     */
    private void afterwards(PushResult result) {
        if (result instanceof PushResult.Down) {
            retryAt = Deadline.after(environment.ticker(), backoff.delay(attempt));
            attempt++;
        } else if (!(result instanceof PushResult.Interrupted)) {
            retryAt = null;
            attempt = 0;
        }
    }

    /** Sends one request, with no lock held. A failure of the API is Companion being down. */
    private PushResult call(PushBook.Push push, Deadline limit) {
        try {
            PushResult result = api.set(push.name(), push.value(), limit);
            LOG.debug("pushed {} {}", push.name(), result.describe());
            return result;
        } catch (RuntimeException e) {
            LOG.warn("The push of {} failed with {}", push.name(), e.getClass().getSimpleName());
            return new PushResult.Down("error");
        }
    }

    /** Refills every guard that was emptied, while the sets' half of the shutdown budget lasts. */
    private void finishEmptiedSets() throws InterruptedException {
        Set<String> givenUp = new HashSet<>();
        for (Step step = nextToFinish(givenUp); step != Step.STOP; step = nextToFinish(givenUp)) {
            PushResult result = call(step.push(), step.limit());
            lock.lock();
            try {
                book.record(step.push(), result);
                if (!(result instanceof PushResult.Ok)) {
                    givenUp.add(book.guardOf(step.push().name()));
                }
            } finally {
                lock.unlock();
            }
        }
    }

    /** Waits, with the lock held, for the spacing, but not beyond the limit. */
    private void awaitSpacing(Deadline limit) throws InterruptedException {
        while (nextStart != null && !nextStart.hasPassed() && !limit.hasPassed()) {
            rounds.incrementAndGet();
            environment.waiter().awaitUntil(wake, nextStart.earlier(limit));
        }
    }

    private Step nextToFinish(Set<String> givenUp) throws InterruptedException {
        lock.lock();
        try {
            if (!book.hasUnfinished(givenUp)) {
                return Step.STOP;
            }
            awaitSpacing(finalSetLimit);
            Optional<PushBook.Push> next = finalSetLimit.hasPassed() ? Optional.empty() : book.nextToFinish(givenUp);
            if (next.isEmpty()) {
                return Step.STOP;
            }
            nextStart = Deadline.after(environment.ticker(), settings.spacing());
            return new Step(next.get(),
                Deadline.after(environment.ticker(), settings.pushDeadline()).earlier(finalSetLimit));
        } finally {
            lock.unlock();
        }
    }

    /** The shutdown push: each given value that Companion does not already hold, within the one budget. */
    private void pushFinal() throws InterruptedException {
        for (Map.Entry<String, String> entry : finalPushes.entrySet()) {
            Step step = nextFinal(entry);
            if (step == Step.STOP) {
                return;
            }
            if (step.push() != null) {
                call(step.push(), step.limit());
            }
        }
    }

    /** Waits, with the lock, for the spacing; null push means nothing to send for this entry, STOP means no time. */
    private Step nextFinal(Map.Entry<String, String> entry) throws InterruptedException {
        lock.lock();
        try {
            if (book.confirms(entry.getKey(), entry.getValue())) {
                return new Step(null, null);
            }
            awaitSpacing(finalBudget);
            if (finalBudget.hasPassed()) {
                LOG.warn("The shutdown push ran out of time before {}", entry.getKey());
                return Step.STOP;
            }
            nextStart = Deadline.after(environment.ticker(), settings.spacing());
            return new Step(new PushBook.Push(entry.getKey(), entry.getValue()),
                Deadline.after(environment.ticker(), settings.pushDeadline()).earlier(finalBudget));
        } finally {
            lock.unlock();
        }
    }
}
