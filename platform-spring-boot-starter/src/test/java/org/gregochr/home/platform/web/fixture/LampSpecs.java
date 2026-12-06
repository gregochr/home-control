package org.gregochr.home.platform.web.fixture;

import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.gregochr.home.platform.core.command.Combination;
import org.gregochr.home.platform.core.command.CommandFamily;
import org.gregochr.home.platform.core.command.CommandSpec;
import org.gregochr.home.platform.core.command.FamilyProjection;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;

/** The fixture's three commands, and how it reads a lamp's reported state. */
public final class LampSpecs {

    /** How long a {@code brighten} may wait before it is dropped as stale. */
    public static final Duration BRIGHTEN_STALE_AFTER = Duration.ofSeconds(5);

    private LampSpecs() {
    }

    /**
     * Sets the power on; it replaces an earlier {@code on}.
     *
     * @return the spec
     */
    public static CommandSpec on() {
        return FakeCommandSpec.named("on").family("power").desired(before -> "on")
            .covers(earlier -> "on".equals(earlier.name())).build();
    }

    /**
     * Flips the power, reading it when the command starts. Two toggles in a row cancel out.
     *
     * @return the spec
     */
    public static CommandSpec toggle() {
        return FakeCommandSpec.named("toggle").family("power").dependsOn("power").readsAtRunTime()
            .desired(before -> before == null ? null : "on".equals(before) ? "off" : "on")
            .combine(earlier -> "toggle".equals(earlier.name())
                ? Optional.of(new Combination.CancelOut())
                : Optional.empty())
            .build();
    }

    /**
     * Raises the brightness by a step. It has no family, goes stale, and merges with an adjacent {@code brighten}.
     *
     * @param step how much to raise it
     * @return the spec
     */
    public static CommandSpec brighten(int step) {
        return FakeCommandSpec.named("brighten").dependsOn("brightness").staleAfter(BRIGHTEN_STALE_AFTER)
            .payload(step).combine(earlier -> "brighten".equals(earlier.name())
                ? Optional.of(new Combination.Merged(brighten(step + (Integer) ((FakeCommandSpec) earlier)
                    .payload())))
                : Optional.empty())
            .build();
    }

    /** Reads a family out of a reported state that is a {@code Map} of family name to value. */
    public static final class Projection implements FamilyProjection {

        @Override
        public Object reported(Object reportedState, CommandFamily family) {
            return reportedState instanceof Map<?, ?> map ? map.get(family.name()) : null;
        }

        @Override
        public boolean settledBy(CommandFamily family, Object settling, Object reported) {
            return Objects.equals(settling, reported);
        }
    }
}
