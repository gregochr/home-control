package org.gregochr.home.hue.command;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.platform.core.ResourceId;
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

    private RampViews() {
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

        Builder armed(double previousAim, double lastAim) {
            this.armed = true;
            this.aimPrev = previousAim;
            this.aimLast = lastAim;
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
                new RampView.Watching(phase, armed, observed, onPending, beforeUnits, aimPrev, aimLast),
                new RampView.Calls(0, null, false, landsAtTick, null),
                new RampView.Nudges(Map.of(), Map.of()));
        }
    }
}
