package org.gregochr.home.platform.core.command;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.problem.ProblemType;

/**
 * The aims of a ramp's calls that its watch judges reports by (STEP-9 2.3): the last two that landed, the ones in
 * doubt, and the history of those that landed ({@link AimHistory}). It is touched only under the owning queue's lock,
 * as the {@link ActiveRamp} that holds it is.
 */
final class WatchedAims {

    private final double beforeUnits;
    private Double prev;
    private Double last;
    private final List<AimHistory.Landed> landed = new ArrayList<>();
    /** Aims of calls that may have reached the device and have not landed: the band covers them until one lands. */
    private final List<Double> doubts = new ArrayList<>();
    private int callFrom = -1;

    WatchedAims(double beforeUnits) {
        this.beforeUnits = beforeUnits;
    }

    /**
     * The call about to be sent aims at {@code units}: the band covers it now, before the result is taken. The band
     * stays anchored on the last aim that landed, however many attempts of one call are sent.
     */
    void aimed(double units) {
        if (callFrom < 0) {
            callFrom = doubts.size();
        }
        doubts.add(units);
    }

    /**
     * The band's two ends: the last two landed aims, or with some aims in doubt the lowest and the highest of them and
     * of the level before the ramp, where no two have landed.
     */
    Double[] watched() {
        if (doubts.isEmpty()) {
            return new Double[] {prev, last};
        }
        double low = prev != null ? prev : beforeUnits;
        double high = last != null ? last : beforeUnits;
        double from = Math.min(low, high);
        double to = Math.max(low, high);
        for (double doubt : doubts) {
            from = Math.min(from, doubt);
            to = Math.max(to, doubt);
        }
        return new Double[] {from, to};
    }

    AimHistory history() {
        return new AimHistory(landed, doubts);
    }

    /**
     * A call landed: its aim joins the history, and the doubt is over. The history keeps the aims a report may still
     * lag to (the longest transition kept, and at least {@link AimHistory#MIN_REACH}, back from now) and the one
     * before them, so no aim a later report can be judged against is dropped.
     */
    void landed(double units, long landsAtTick, long nowTick) {
        prev = last;
        doubts.clear();
        last = units;
        landed.add(new AimHistory.Landed(units, landsAtTick, Math.max(0L, landsAtTick - nowTick)));
        long reach = AimHistory.MIN_REACH.toNanos();
        for (AimHistory.Landed aim : landed) {
            reach = Math.max(reach, aim.transitionNanos());
        }
        long cutoff = nowTick - reach;
        int stale = 0;
        while (stale < landed.size() && landed.get(stale).landsAtTick() - cutoff < 0) {
            stale++;
        }
        if (stale > 1) {
            landed.subList(0, stale - 1).clear();
        }
        if (landed.size() > AimHistory.MAX_LANDED) {
            landed.subList(0, landed.size() - AimHistory.MAX_LANDED).clear();
        }
    }

    /**
     * Takes back the aims of a call the device refused (it is rate limited), which certainly did not apply them. A
     * call that timed out or lost its connection may have been applied, so its aim stays until a call lands.
     */
    void takeBackIfRefused(Outcome.Executed result) {
        if (result instanceof Outcome.Failed failed && failed.problem().type() == ProblemType.RATE_LIMITED) {
            takeBack();
        }
    }

    /** The call in progress certainly did not apply what it aimed at: its aims leave the band. */
    void takeBack() {
        if (callFrom >= 0) {
            doubts.subList(callFrom, doubts.size()).clear();
        }
    }

    /** A call's result has been taken: the next call's aims are a new call's. */
    void callOver() {
        callFrom = -1;
    }
}
