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
    private final double beforeHigh;
    private Double prev;
    private Double last;
    private final List<AimHistory.Landed> landed = new ArrayList<>();
    /** Aims of calls that may have reached the device and have not landed: the band covers them until one lands. */
    private final List<Double> doubts = new ArrayList<>();
    private int callFrom = -1;
    private boolean pruned;

    WatchedAims(double beforeUnits) {
        this(beforeUnits, beforeUnits);
    }

    /** The levels the rooms had before the ramp run from {@code beforeUnits} (lowest) to {@code beforeHigh}. */
    WatchedAims(double beforeUnits, double beforeHigh) {
        this.beforeUnits = beforeUnits;
        this.beforeHigh = beforeHigh;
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
     * of the levels before the ramp (the lowest and highest of any tracked room's), where none has landed.
     */
    Double[] watched() {
        if (doubts.isEmpty()) {
            return new Double[] {prev, last};
        }
        // With no aim landed the levels before the ramp are in the band; once one has, they are the watch's to bound in
        // time (WatchBand), since a call in doubt may be long.
        double from = last == null ? beforeUnits : Math.min(prev != null ? prev : last, last);
        double to = last == null ? beforeHigh : Math.max(prev != null ? prev : last, last);
        for (double doubt : doubts) {
            from = Math.min(from, doubt);
            to = Math.max(to, doubt);
        }
        return new Double[] {from, to};
    }

    AimHistory history() {
        return new AimHistory(landed, doubts, pruned);
    }

    /**
     * A call landed: its aim joins the history, and the doubt is over. Each aim stays reportable for its own transition
     * (at least {@link AimHistory#MIN_REACH}) after it lands, which never grows, so what is dropped here is never
     * needed again: everything before the aim landed just before the oldest reportable one. Nothing reportable is ever
     * dropped, so the history is as long as the calls that fit in one transition: at most one a second per bridge (the
     * limiter's spacing).
     */
    void landed(double units, long landsAtTick, long transitionNanos, long nowTick) {
        prev = last;
        doubts.clear();
        last = units;
        landed.add(new AimHistory.Landed(units, landsAtTick, transitionNanos));
        // Drops only what is before the aim ahead of the oldest reportable one, so the aim before every reportable aim
        // is kept (an aim later in the list is never dropped).
        int first = AimHistory.oldestReportable(landed, nowTick);
        if (first > 1) {
            landed.subList(0, first - 1).clear();
            pruned = true;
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
