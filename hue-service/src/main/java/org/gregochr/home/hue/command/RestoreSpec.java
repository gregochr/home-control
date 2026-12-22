package org.gregochr.home.hue.command;

import java.util.Optional;

import org.gregochr.home.hue.catalogue.HueFamilyProjection;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;

/**
 * Fades a room or zone back to its snapshot (PLAN 6.6). It is in the {@code lighting} family but covers nothing, so
 * it never supersedes a queued command, and it never combines. Off, all-off and a scene recall queued after it cover
 * it. Its {@code desired} is the value before it, unchanged: a spec's hooks must be pure, and a value read from the
 * snapshot would go stale when a snapshot is replaced. It leaves no settling value after it succeeds: it has no
 * target of its own to wait for, and holding the value before it would make a command that reads the state (a
 * toggle, a brightness step) act on the state before the fade.
 *
 * @param lengthMs how long the fade runs from the moment the command was accepted, in milliseconds; the executor
 *     turns it into an end time
 */
public record RestoreSpec(int lengthMs) implements HueSpec {

    @Override
    public String name() {
        return "restore";
    }

    @Override
    public Optional<CommandFamily> family() {
        return Optional.of(HueFamilyProjection.LIGHTING);
    }

    @Override
    public boolean covers(CommandSpec earlier) {
        return false;
    }

    @Override
    public boolean settlesOnApply() {
        return true;
    }

    @Override
    public Object desired(Object before) {
        return before;
    }
}
