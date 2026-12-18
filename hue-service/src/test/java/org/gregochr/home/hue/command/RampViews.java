package org.gregochr.home.hue.command;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.AimHistory;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.platform.core.ramp.RampPlan;
import org.gregochr.home.platform.core.time.Ticker;

/** Builds the published {@link RampView} of a ramp, so a test can ask the pure Hue classes about it. */
final class RampViews {

    static final Instant START = Instant.parse("2026-12-05T10:00:00Z");
    static final long START_TICK = 1_000_000_000_000L;
    static final long SECOND = 1_000_000_000L;
    /** The tick the watch reads in a test unless it moves it: a minute and a half into the ramp. */
    static final long NOW_TICK = START_TICK + 90 * SECOND;

    private RampViews() {
    }

    /** A brightness in percent, in the ramp's units. */
    static double units(double percent) {
        return HueScales.BRIGHTNESS.toUnits(percent);
    }

    /** A linear ramp over a minute from 20 to 80 percent on room 1, started at {@link #START_TICK}. */
    static Builder linear() {
        return new Builder(RampPlan.ofValues(Curve.LINEAR, HueScales.BRIGHTNESS, 20, 80, null, null, 60_000));
    }

    static final class Builder {

        private final RampPlan plan;
        private ResourceId resource = Fx.ROOM_1;
        private long sequence = 1;
        private boolean thenOff;
        private boolean noop;
        private boolean armed;
        private boolean observed;
        private boolean onPending;
        private double beforeUnits = 50;
        private Double aimPrev;
        private Double aimLast;
        private final List<AimHistory.Landed> landed = new ArrayList<>();
        private final List<Double> doubts = new ArrayList<>();
        private boolean pruned;
        private long landsAtTick = START_TICK;
        private RampView.Phase phase = RampView.Phase.RUNNING;
        private final CommandId id = new CommandId(UUID.randomUUID());

        Builder(RampPlan plan) {
            this.plan = plan;
        }

        Builder on(ResourceId group) {
            this.resource = group;
            return this;
        }

        Builder sequence(long value) {
            this.sequence = value;
            return this;
        }

        Builder thenOff() {
            this.thenOff = true;
            return this;
        }

        Builder noop() {
            this.noop = true;
            return this;
        }

        /**
         * The last two calls aimed at these levels, the earlier one long landed and the last one gliding at
         * {@link #NOW_TICK}, so exactly these two are in reach.
         */
        Builder armed(double previousAim, double lastAim) {
            return landed(previousAim, NOW_TICK - 10 * SECOND).landed(lastAim, NOW_TICK + SECOND);
        }

        /** A call aimed at a level and its glide ends at a tick; calls are added oldest first. */
        Builder landed(double units, long landsAt) {
            return landed(units, landsAt, SECOND);
        }

        /** As {@link #landed(double, long)}, for a call whose transition lasts {@code transition} nanoseconds. */
        Builder landed(double units, long landsAt, long transition) {
            this.armed = true;
            this.aimPrev = aimLast;
            this.aimLast = units;
            landed.add(new AimHistory.Landed(units, landsAt, transition));
            return this;
        }

        /** An older aim has been dropped from the history. */
        Builder pruned() {
            this.pruned = true;
            return this;
        }

        /** A call that may have reached the bridge and has not landed. */
        Builder doubt(double units) {
            doubts.add(units);
            return this;
        }

        Builder observed() {
            this.observed = true;
            return this;
        }

        Builder onPending() {
            this.onPending = true;
            return this;
        }

        Builder beforeUnits(double units) {
            this.beforeUnits = units;
            return this;
        }

        Builder landsAt(long tick) {
            this.landsAtTick = tick;
            return this;
        }

        Builder phase(RampView.Phase value) {
            this.phase = value;
            return this;
        }

        CommandId id() {
            return id;
        }

        RampView build() {
            QueuedCommand command = new QueuedCommand(new OffSpec(null), id, resource, START, "test", sequence,
                START_TICK);
            long endTick = START_TICK + Ticker.nanos(Duration.ofMillis(plan.durationMs()));
            return new RampView(new RampView.Slot(command, resource, START, "key", "fingerprint"),
                new RampView.Course(plan, plan.schedule(), START, START_TICK, endTick, thenOff, noop),
                new RampView.Watching(phase, armed, observed, onPending, beforeUnits, aimPrev, aimLast,
                    new AimHistory(landed, doubts, pruned)),
                new RampView.Calls(0, null, false, landsAtTick, null),
                new RampView.Nudges(Map.of(), Map.of()));
        }
    }
}
