package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.RampEffect;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Play, pause, play-or-pause, next and previous, all on the room's coordinator. They are relative (a recovered
 * speaker must not replay a burst; a pause may wait
 * longer, {@link SonosSpec#PAUSE_LIMIT}), depend on the room's grouping, and never combine: a pair of {@code playpause}
 * presses does not cancel, because where it ends depends on what the speaker was doing.
 *
 * @param action which transport action
 */
public record TransportSpec(Action action) implements SonosSpec {

    /** The five transport actions. */
    public enum Action {
        /** Start playing. */
        PLAY("play"),
        /** Pause. */
        PAUSE("pause"),
        /** Pause if the coordinator is playing, else play. */
        PLAYPAUSE("playpause"),
        /** Skip to the next track. */
        NEXT("next"),
        /** Go back to the previous track. */
        PREVIOUS("previous");

        private final String label;

        Action(String label) {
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
        return action.label();
    }

    /**
     * A pause ends a ramp when it is accepted: any stop cancels it (owner, 2026-12-16). A play-or-pause does not: what
     * it does depends on what the speaker is doing when it runs, so the runner ends the ramps if it pauses, and a
     * play-or-pause that resumes leaves a fade-in that was installed while paused to go on.
     */
    @Override
    public RampEffect onRamp(CommandFamily ramping) {
        return action == Action.PAUSE ? new RampEffect.Cancel(CancelReason.PAUSED) : RampEffect.NONE;
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(SonosKinds.GROUPING);
    }

    @Override
    public boolean readsAtRunTime() {
        return action == Action.PLAYPAUSE;
    }

    @Override
    public Optional<Duration> staleAfter() {
        return Optional.of(action == Action.PAUSE ? PAUSE_LIMIT : RELATIVE_LIMIT);
    }
}
