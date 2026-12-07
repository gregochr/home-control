package org.gregochr.home.hue.command;

import java.util.Optional;
import java.util.Set;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Remembers every light of a room or zone as it is now (PLAN 6.6). It changes nothing, so it has no family and is
 * never superseded; it depends on {@code lighting}, so a later lighting command cannot supersede an earlier one
 * across it, and the snapshot sees the room as the commands before it left it.
 */
public record SnapshotSpec() implements HueSpec {

    @Override
    public String name() {
        return "snapshot";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.empty();
    }

    @Override
    public Set<CommandFamily> dependsOn() {
        return Set.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public Object desired(Object before) {
        return before;
    }
}
