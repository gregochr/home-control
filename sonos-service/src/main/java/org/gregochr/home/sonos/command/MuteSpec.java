package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.sonos.room.MuteValue;
import org.gregochr.home.sonos.room.SonosKinds;

/**
 * Mutes, unmutes or toggles one room's own player. {@code mute} and {@code unmute} are absolute and never stale: each
 * replaces the room's mute wholesale, so it covers an earlier mute, unmute or toggle of the room. A toggle is
 * relative: it is judged on the speaker when it runs, so N presses flip N times, it goes stale after
 * {@link #RELATIVE_LIMIT}, and it never combines with another toggle (a stale first press plus a second press made
 * because nothing happened must still flip once).
 *
 * @param action which action
 */
public record MuteSpec(Action action) implements SonosSpec {

    /** The three mute actions. */
    public enum Action {
        /** Mute the room. */
        MUTE("mute"),
        /** Unmute the room. */
        UNMUTE("unmute"),
        /** Mute the room if it is not muted, else unmute it, judged on the speaker when the command runs. */
        TOGGLE("mute-toggle");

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

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(SonosKinds.MUTE);
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return action == Action.TOGGLE ? Set.of(SonosKinds.MUTE) : Set.of();
    }

    @Override
    public boolean readsAtRunTime() {
        return action == Action.TOGGLE;
    }

    @Override
    public Optional<Duration> staleAfter() {
        return action == Action.TOGGLE ? Optional.of(RELATIVE_LIMIT) : Optional.empty();
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return action != Action.TOGGLE && earlier instanceof MuteSpec;
    }

    @Override
    public Object desired(Object before) {
        return switch (action) {
            case MUTE -> new MuteValue(true);
            case UNMUTE -> new MuteValue(false);
            case TOGGLE -> before instanceof MuteValue known ? new MuteValue(!known.muted()) : null;
        };
    }
}
