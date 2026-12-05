package org.gregochr.home.platform.core.command;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;

/**
 * Command specs shaped like the Hue and Sonos commands of docs/PLAN.md section 3.3, built from
 * {@link FakeCommandSpec}.
 */
final class TestSpecs {

    static final String LIGHTING = "lighting";
    static final String GROUPING = "grouping";
    static final String VOLUME = "volume";
    static final Duration FIVE_SECONDS = Duration.ofSeconds(5);

    private record Fields(Set<String> names) {
    }

    private TestSpecs() {
    }

    private static boolean isOneOf(CommandSpec earlier, String... names) {
        return Arrays.asList(names).contains(earlier.name());
    }

    private static Object flip(Object before, Object a, Object b) {
        if (before == null) {
            return null;
        }
        return a.equals(before) ? b : a;
    }

    // Hue lighting

    static FakeCommandSpec on() {
        return FakeCommandSpec.named("on").family(LIGHTING).desired(before -> "on")
            .covers(earlier -> isOneOf(earlier, "on", "off")).build();
    }

    static FakeCommandSpec off() {
        return FakeCommandSpec.named("off").family(LIGHTING).desired(before -> "off")
            .covers(earlier -> true).build();
    }

    /** A toggle reads the lighting state at run time; two toggles in a row cancel out. */
    static FakeCommandSpec toggle() {
        return FakeCommandSpec.named("toggle").family(LIGHTING).dependsOn(LIGHTING).readsAtRunTime()
            .desired(before -> flip(before, "off", "on"))
            .combine(earlier -> "toggle".equals(earlier.name())
                ? Optional.of(new Combination.CancelOut())
                : Optional.empty())
            .build();
    }

    static FakeCommandSpec recall() {
        return FakeCommandSpec.named("recall").family(LIGHTING).desired(before -> "scene")
            .covers(earlier -> isOneOf(earlier, "on", "light", "recall")).build();
    }

    /**
     * A partial light update: it covers only earlier light updates whose fields it includes, and merges with an
     * adjacent light update into one that sets the union of the fields.
     */
    static FakeCommandSpec light(String... fields) {
        Set<String> mine = Set.of(fields);
        return FakeCommandSpec.named("light").family(LIGHTING).payload(new Fields(mine))
            .desired(before -> "light" + new TreeSet<>(mine))
            .covers(earlier -> "light".equals(earlier.name()) && mine.containsAll(fieldsOf(earlier)))
            .combine(earlier -> {
                if (!"light".equals(earlier.name())) {
                    return Optional.empty();
                }
                Set<String> union = new HashSet<>(mine);
                union.addAll(fieldsOf(earlier));
                return Optional.of(new Combination.Merged(light(union.toArray(String[]::new))));
            })
            .build();
    }

    static Set<String> fieldsOf(CommandSpec spec) {
        return ((Fields) ((FakeCommandSpec) spec).payload()).names();
    }

    /** A command of its own family that depends on nothing and covers nothing. */
    static FakeCommandSpec independent(String name) {
        return FakeCommandSpec.named(name).family("other-" + name).build();
    }

    /** A command with no family, dependencies or combinations. */
    static FakeCommandSpec plain(String name) {
        return FakeCommandSpec.named(name).build();
    }

    // Sonos

    static FakeCommandSpec setVolume(int level) {
        return FakeCommandSpec.named("set-volume").family(VOLUME).desired(before -> level)
            .covers(earlier -> true).build();
    }

    /** A relative volume step: no family, depends on volume, goes stale, and merges with an adjacent step. */
    static FakeCommandSpec volumeUp(int steps) {
        return FakeCommandSpec.named("volume-up").dependsOn(VOLUME).staleAfter(FIVE_SECONDS).payload(steps)
            .combine(earlier -> "volume-up".equals(earlier.name())
                ? Optional.of(new Combination.Merged(volumeUp(steps + (Integer) ((FakeCommandSpec) earlier)
                    .payload())))
                : Optional.empty())
            .build();
    }

    static FakeCommandSpec group() {
        return FakeCommandSpec.named("group").family(GROUPING).desired(before -> "grouped")
            .covers(earlier -> true).build();
    }

    static FakeCommandSpec ungroup() {
        return FakeCommandSpec.named("ungroup").family(GROUPING).desired(before -> "alone")
            .covers(earlier -> true).build();
    }

    /** It reads the grouping at run time, so it depends on its own family and never supersedes. */
    static FakeCommandSpec groupToggle() {
        return FakeCommandSpec.named("group-toggle").family(GROUPING).dependsOn(GROUPING).readsAtRunTime()
            .desired(before -> flip(before, "grouped", "alone")).covers(earlier -> true).build();
    }

    /** A transport command: it acts through the grouping and has no family of its own. */
    static FakeCommandSpec favourite() {
        return FakeCommandSpec.named("favourite").dependsOn(GROUPING).staleAfter(FIVE_SECONDS).build();
    }

    static FakeCommandSpec playpause() {
        return FakeCommandSpec.named("playpause").dependsOn(GROUPING).readsAtRunTime()
            .staleAfter(FIVE_SECONDS).build();
    }
}
