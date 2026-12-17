package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.VolumeValue;

/**
 * Volume up and down: a step relative to the volume the room has when the command runs. Steps in the same
 * direction that queue up side by side merge into one bigger step; an up and a down never cancel, because a cap or
 * zero can clip either, so they are not exact inverses.
 *
 * @param direction up or down
 * @param steps how many steps (merging adds them)
 * @param stepSize the volume change of one step
 * @param cap the room's volume cap when the command was accepted
 */
public record VolumeStepSpec(Direction direction, int steps, int stepSize, int cap) implements SonosSpec {

    /** The most steps a merged command carries: more than that is already the whole range. */
    public static final int MAX_STEPS = 100;

    /** Which way. */
    public enum Direction {
        /** Louder. */
        UP("volume-up"),
        /** Quieter. */
        DOWN("volume-down");

        private final String label;

        Direction(String label) {
            this.label = label;
        }

        /**
         * The command's name.
         *
         * @return the name
         */
        public String label() {
            return label;
        }
    }

    @Override
    public String name() {
        return direction.label();
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(SonosKinds.VOLUME);
    }

    @Override
    public Optional<Duration> staleAfter() {
        return Optional.of(RELATIVE_LIMIT);
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        if (earlierAdjacent instanceof VolumeStepSpec earlier && earlier.direction == direction) {
            return Optional.of(new Combination.Merged(new VolumeStepSpec(direction,
                Math.min(MAX_STEPS, earlier.steps + steps), stepSize, cap)));
        }
        return Optional.empty();
    }

    /** A nudge does not end a ramp on its room: the ramp rebases to the level the nudge reached. */
    @Override
    public RampEffect onRamp(CommandFamily ramping) {
        return new RampEffect.Rebase(applied -> ((VolumeValue) applied).volume());
    }

    /**
     * Works out the volume this command asks for. Up never lowers a volume that is already above the cap (set from
     * the Sonos app), and never goes past it; down goes no lower than 0 and no higher than the cap, so down from a
     * volume above the cap lands on the cap.
     *
     * @param current the room's volume now
     * @return the volume to set, equal to {@code current} when there is nothing to do
     */
    public int target(int current) {
        int change = steps * stepSize;
        if (direction == Direction.UP) {
            return current >= cap ? current : Math.min(cap, current + change);
        }
        return Math.min(cap, Math.max(0, current - change));
    }
}
