package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/** A command that does nothing: when it is final, everything queued before it on the same room is too. */
public record Marker() implements CommandSpec {

    @Override
    public String name() {
        return "marker";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.empty();
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of();
    }

    @Override
    public boolean readsAtRunTime() {
        return false;
    }

    @Override
    public Optional<Duration> staleAfter() {
        return Optional.empty();
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public Optional<Combination> combineWith(CommandSpec earlierAdjacent) {
        return Optional.empty();
    }

    @Override
    public Object desired(Object before) {
        return before;
    }
}
