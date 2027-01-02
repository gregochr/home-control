package org.gregochr.home.hue.state.model;

import java.io.IOException;
import java.util.Random;

import org.gregochr.home.platform.core.time.Deadline;

/** What a step of the script does, and what falls in between. */
final class HueMoves {

    private static final int[] SPANS = {1, 1, 2, 3, 5, 9, 15, 30, 45, 58, 61, 70, 130, 300};

    private final HueRun run;
    private final HueBridge bridge;
    Random random;

    HueMoves(HueRun run, HueBridge bridge, long seed) {
        this.run = run;
        this.bridge = bridge;
        this.random = new Random(seed);
    }

    void apply(HueScript.Step step, Deadline deadline) {
        random = new Random(step.seed());
        run.log("== " + step.kind() + " " + step.value());
        int value = step.value();
        switch (step.kind()) {
            case ADVANCE -> run.wait(SPANS[value % SPANS.length] * HueRun.SECOND, deadline);
            case TICK -> run.pass(deadline);
            case PROBE, RECONCILE, TOPOLOGY, RESUME -> besideStep(step.kind(), value);
            case RESTART -> run.restart();
            default -> trouble(step.kind(), value);
        }
    }

    private void besideStep(HueScript.Kind kind, int value) {
        if (kind == HueScript.Kind.RESUME) {
            run.life.resume(value);
            return;
        }
        if (kind == HueScript.Kind.PROBE) {
            run.life.probe();
        } else if (kind == HueScript.Kind.RECONCILE) {
            run.life.reconcile();
        } else {
            run.life.topology();
        }
        resumeSome();
    }

    /** A background read just started goes some of its way, or all of it. */
    private void resumeSome() {
        for (int i = random.nextInt(8); i > 0; i--) {
            run.life.resume(run.life.sides.size() - 1);
        }
    }

    private void trouble(HueScript.Kind kind, int value) {
        HueNet.Stream stream = run.life.stream;
        switch (kind) {
            case CHANGE -> bridge.change(value, true);
            case SILENT_CHANGE -> bridge.change(value, false);
            case STREAM_DROP, STREAM_FAIL -> {
                if (stream != null) {
                    bridge.endStream(stream,
                        kind == HueScript.Kind.STREAM_DROP ? null : new IOException("Connection reset"));
                }
            }
            case MODE -> mode(value, stream);
            case HEAL -> bridge.heal();
            case FAIL_READ -> bridge.failReads(1 + value % 3);
            case SLOW_READ -> bridge.slowNextRead();
            default -> {
                for (int i = 0; i < 4; i++) {
                    bridge.change(value + i, true);
                }
            }
        }
    }

    private void mode(int value, HueNet.Stream stream) {
        HueBridge.Mode[] modes = HueBridge.Mode.values();
        HueBridge.Mode mode = modes[1 + value % (modes.length - 1)];
        bridge.mode(mode);
        if ((mode == HueBridge.Mode.REFUSED || mode == HueBridge.Mode.BOOTING) && stream != null && value % 3 == 0) {
            bridge.endStream(stream, new IOException("Connection reset"));
        }
    }

    /** At a place where no lock of the service is held, or only the timer's own. */
    void fallIn(String where) {
        // a timer's task that has started, run just as a stream is told heard: the window of the stale timer
        if (where.equals("told streamHeard") && !run.life.started.isEmpty() && random.nextBoolean()) {
            run.nested(this::runOneStarted);
        }
        if (random.nextInt(8) != 0) {
            return;
        }
        run.nested(() -> {
            for (int i = random.nextInt(3); i >= 0; i--) {
                int what = random.nextInt(16);
                run.log("  [during " + where + "] " + what);
                // a timer is armed and cancelled with locks of the service held: no other thread gets in there
                if (where.endsWith("a timer") && what != 3 && what != 5 && what != 11) {
                    continue;
                }
                if (what < 8) {
                    world(what);
                } else {
                    reads(what);
                }
            }
        });
    }

    private void runOneStarted() {
        run.life.started.remove(random.nextInt(run.life.started.size())).run();
    }

    private void world(int what) {
        switch (what) {
            case 3 -> run.advance((1 + random.nextInt(10)) * HueRun.SECOND);
            case 4 -> {
                if (run.life.stream != null) {
                    bridge.endStream(run.life.stream,
                        random.nextBoolean() ? null : new IOException("Connection reset"));
                }
            }
            case 5 -> bridge.change(random.nextInt(1000), true);
            case 6 -> {
                bridge.mode(HueBridge.Mode.values()[random.nextInt(HueBridge.Mode.values().length)]);
                run.oracle.healthyFrom(run.now());
            }
            case 7 -> bridge.heal();
            default -> {
                if (!run.life.started.isEmpty()) {
                    runOneStarted();
                }
            }
        }
    }

    private void reads(int what) {
        switch (what) {
            case 8, 9 -> {
                run.life.probe();
                run.life.resume(random.nextInt(8));
            }
            case 10 -> {
                run.life.reconcile();
                run.life.resume(random.nextInt(8));
            }
            case 12 -> {
                run.life.topology();
                resumeSome();
            }
            case 13, 14, 15 -> run.life.resume(random.nextInt(8));
            default -> bridge.change(random.nextInt(1000), false);
        }
    }
}
