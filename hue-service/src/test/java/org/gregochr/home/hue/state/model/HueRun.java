package org.gregochr.home.hue.state.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.ScheduledHandle;
import org.gregochr.home.platform.core.time.Scheduler;
import org.gregochr.home.platform.core.time.Waiter;

/**
 * The real stream loop, health, probe, reconciliation and catalogue over a fake bridge, on one thread: the script
 * plays wherever the loop waits, and other threads' work falls in wherever no lock of the service is held. The model
 * is the Hue row of ADR-0045's table, fed only with what happens at the network, and judged wherever the loop waits.
 */
final class HueRun implements Waiter, Scheduler {

    // before anything of a seed: see Hashes
    static {
        Hashes.pin();
    }

    record Fault(String kind, String detail, int step) {
    }

    static final long SECOND = 1_000_000_000L;

    final ManualClock clock = new ManualClock();
    final HueBridge bridge;
    final HueOracle oracle = new HueOracle(this);
    Life life;
    /** The story told by hand, or null in a run drawn from a seed. */
    HueStory story;
    private final long seed;
    private final List<HueScript.Step> steps;
    private final HueMoves moves;
    private final boolean interleaved;
    private final boolean logging;
    private final List<String> log = new ArrayList<>();
    private int next;
    private int settling;
    private long settledFrom;
    private boolean changedLate;
    private long changedAt;
    /** What was published at the last judgement: stopping the service says everything is lost. */
    private java.util.Map<String, Object> atLastJudgement = java.util.Map.of();
    private long lastJudged;
    /** What the service caught and only logged. */
    private Swallowed swallowed;
    /** The timer being cancelled, for a story to have it fire all the same. */
    Timer cancelling;
    private long advanceLeft;
    private int depth;
    private boolean restart;

    HueRun(long seed, List<HueScript.Step> steps, boolean interleaved, boolean logging) {
        this.seed = seed;
        this.steps = steps;
        this.interleaved = interleaved;
        this.logging = logging;
        this.bridge = new HueBridge(this);
        this.moves = new HueMoves(this, bridge, seed);
    }

    static HueRun play(long seed, List<HueScript.Step> steps, boolean interleaved, boolean logging) {
        HueRun run = played(new HueRun(seed, steps, interleaved, logging));
        if (interleaved && run.fault() == null) {
            // what the bridge really has, as a service that never missed anything reports it
            HueRun witness = new HueRun(seed, List.of(), false, false);
            witness.bridge.take(run.bridge);
            played(witness);
            run.oracle.agrees(run.atLastJudgement, witness.atLastJudgement);
        }
        return run;
    }

    private static HueRun played(HueRun run) {
        run.swallowed = Swallowed.watch();
        try {
            do {
                run.restart = false;
                run.live();
            } while (run.restart);
        } catch (RuntimeException | AssertionError e) {
            StringBuilder at = new StringBuilder();
            for (StackTraceElement element : e.getStackTrace()) {
                if (at.length() < 800) {
                    at.append(' ').append(element);
                }
            }
            run.oracle.fault = new Fault("CRASH " + e.getClass().getSimpleName(), e + at.toString(), run.next);
        } finally {
            run.swallowed.unwatch();
        }
        if (run.swallowed.first() != null) {
            run.oracle.failNow("SWALLOWED", run.swallowed.first());
        }
        return run;
    }

    Fault fault() {
        return oracle.fault;
    }

    long judged() {
        return oracle.judged;
    }

    List<String> log() {
        return log;
    }

    void log(String line) {
        if (logging) {
            log.add(String.format("%8.1fs %s", now() / 1e9, line));
        }
    }

    long now() {
        return Duration.between(ManualClock.DEFAULT_START, clock.instant()).toNanos();
    }

    /** The number of the step being played. */
    int step() {
        return next;
    }

    void restart() {
        restart = true;
    }

    void live() {
        Life started = new Life();
        life = started;
        // the monitor's two periods
        started.probeDue = now() + 30 * SECOND;
        started.reconcileDue = now() + 300 * SECOND;
        oracle.healthyFrom(now());
        started.seams = HueService.over(this, started, seed);
        started.seams.run();
        started.seams.kill();
        while (!started.sides.isEmpty()) {
            life.resume(0);
        }
    }

    void published(String resource, Record before, Record now) {
        if (interleaved) {
            oracle.published(resource, before, now);
        }
    }

    /** The listener has been told, and has published what it makes of it. */
    void told(String name, String argument) {
        log("told " + name + argument);
        if (name.equals("online") || name.equals("streamHeard") || name.equals("streamLost")) {
            life.connectionTold = true;
        }
        if (interleaved && name.equals("online") && argument.equals(" false")) {
            oracle.offlineTold();
        }
        hook("told " + name);
    }

    // ---- the loop's waits: where the script plays ----------------------------

    @Override
    public boolean awaitUntil(Condition condition, Deadline deadline) {
        if (Side.ON.get() != null) {
            clock.advance(Duration.ofSeconds(1));
            return false;
        }
        if (oracle.fault != null || restart) {
            life.seams.stop();
            return false;
        }
        // a real wait lets its lock go: without that nothing beside the loop could say or force anything meanwhile
        List<Runnable> back = new ArrayList<>();
        for (ReentrantLock lock : life.seams.waitLocks()) {
            while (lock.isHeldByCurrentThread()) {
                lock.unlock();
                back.add(lock::lock);
            }
        }
        try {
            return waited(deadline);
        } finally {
            back.forEach(Runnable::run);
        }
    }

    private boolean waited(Deadline deadline) {
        if (story != null) {
            turn(deadline);
        } else if (depth > 0) {
            // a wait inside a call that fell into a hook: let the time pass
            clock.advance(Duration.ofSeconds(1));
            return false;
        } else {
            drainStarted();
            judge();
            if (advanceLeft > 0) {
                pass(deadline);
            } else if (next < steps.size()) {
                moves.apply(steps.get(next++), deadline);
            } else {
                settle(deadline);
            }
        }
        return !deadline.hasPassed();
    }

    private void turn(Deadline deadline) {
        Runnable turn = story.next();
        if (turn == null) {
            life.seams.stop();
        } else {
            turn.run();
            wait(5 * SECOND, deadline);
        }
    }

    private void judge() {
        if (oracle.fault != null || depth > 0 || !life.started.isEmpty() || !life.sides.isEmpty()) {
            return;
        }
        oracle.snapshot();
        if (!interleaved) {
            atLastJudgement = new java.util.LinkedHashMap<>(life.reported);
        }
        if (interleaved) {
            lastJudged = now();
            atLastJudgement = new java.util.LinkedHashMap<>(life.reported);
            oracle.judge();
        }
    }

    /** What the timers started is run, mostly before the loop goes on. */
    private void drainStarted() {
        while (!life.started.isEmpty() && (!interleaved || moves.random.nextInt(4) != 0)) {
            life.started.remove(moves.random.nextInt(life.started.size())).run();
        }
        // background reads move on too, though one may be left standing across what comes next
        for (int i = 0; i < 40 && !life.sides.isEmpty()
                && (!interleaved || moves.random.nextInt(4) != 0); i++) {
            life.resume(moves.random.nextInt(8));
        }
    }

    /** Begins letting that long pass. */
    void wait(long nanos, Deadline deadline) {
        advanceLeft = nanos;
        pass(deadline);
    }

    /** Lets time pass, no further than the loop's own deadline, firing timers as they fall due. */
    void pass(Deadline deadline) {
        long piece = Math.min(advanceLeft, Math.min(5 * SECOND, Math.max(1, deadline.remaining().toNanos())));
        advance(piece);
        advanceLeft -= piece;
    }

    void advance(long nanos) {
        clock.advance(Duration.ofNanos(nanos));
        if (life.probeDue <= now()) {
            life.probeDue = now() + 30 * SECOND;
            life.started.add(life::probe);
        }
        if (life.reconcileDue <= now()) {
            life.reconcileDue = now() + 300 * SECOND;
            life.started.add(life::reconcile);
        }
        for (int i = 0; i < life.timers.size(); i++) {
            Timer timer = life.timers.get(i);
            if (timer.cancelled || timer.due <= now()) {
                life.timers.remove(i--);
                if (!timer.cancelled) {
                    log("timer fired");
                    life.started.add(timer.task);
                }
            }
        }
    }

    private void healSettling() {
        if (settling == 0) {
            log("== SETTLE");
            settledFrom = now();
            bridge.heal();
            oracle.healthyFrom(now());
        }
        if (settling == 1) {
            // something fell into the first pass of the settling and may have broken the bridge again
            bridge.heal();
            // a change that was never told is for a later full read to bring: the stream drops once, so there is one
            if (life.stream != null) {
                bridge.endStream(life.stream, new java.io.IOException("Connection reset"));
            }
        }
    }

    /** Long since caught up: two last changes the stream tells and no read has to bring. */
    private void lateChanges() {
        if (interleaved && !changedLate && oracle.healthyFor(150 * SECOND)) {
            changedLate = true;
            changedAt = now();
            // a brightness for each of five groups in turn, and one switched
            for (int value = 5; value < 10; value++) {
                bridge.change(value, true);
            }
            bridge.change(11, true);
        }
    }

    private void settle(Deadline deadline) {
        healSettling();
        lateChanges();
        // not over before what is published after the late changes has been judged
        boolean done = oracle.healthyFor(HueOracle.BOUND + 40 * SECOND)
            && (!changedLate || lastJudged > changedAt);
        if (++settling > 600 || done) {
            // a run that never came to rest, or was not judged after its long healthy spell, has proved nothing
            if (interleaved && (!done || lastJudged < settledFrom + HueOracle.BOUND)) {
                oracle.failNow("NEVER-QUIET", "settling ended with no judgement of the healthy end; started="
                    + life.started.size() + " sides=" + life.sides.size());
            }
            life.seams.stop();
            return;
        }
        advanceLeft = deadline.remaining().toNanos();
        pass(deadline);
        if (advanceLeft > 0) {
            advanceLeft = 0;
        }
    }

    // ---- what falls in between -----------------------------------------------

    void hook(String where) {
        if (story != null) {
            story.hooked(where);
            return;
        }
        // a background read's own calls are not places for the harness to move: it stands at its requests instead
        if (Side.ON.get() == null && interleaved && depth < 2 && !restart && (next < steps.size() || settling <= 1)) {
            moves.fallIn(where);
        }
    }

    void nested(Runnable work) {
        depth++;
        try {
            work.run();
        } finally {
            depth--;
        }
    }

    // ---- the fake scheduler --------------------------------------------------

    @Override
    public ScheduledHandle schedule(Runnable task, Duration delay) {
        hook("arming a timer");
        Timer timer = new Timer(this, task, now() + delay.toNanos());
        life.timers.add(timer);
        return timer;
    }

    @Override
    public ScheduledHandle scheduleAtFixedRate(Runnable task, Duration initialDelay, Duration period) {
        throw new IllegalStateException("the stream loop has no periodic timer");
    }
}
